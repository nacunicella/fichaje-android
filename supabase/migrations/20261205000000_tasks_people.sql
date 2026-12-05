-- Tareas para varias personas y pasos con responsable.
-- Se puede correr más de una vez.

-- Además de assignee_id (la primera persona), la tarea puede ser de otras más.
alter table public.tasks add column if not exists co_assignees uuid[] not null default '{}';
-- Quién la tiene en curso ahora (con varias personas ya no alcanza con assignee_id).
alter table public.tasks add column if not exists running_by uuid references public.members (id) on delete set null;
-- Cada paso puede tener su responsable (null = cualquiera de la tarea).
alter table public.task_steps add column if not exists assignee_id uuid references public.members (id) on delete set null;

create index if not exists tasks_co_assignees on public.tasks using gin (co_assignees);
create index if not exists task_steps_assignee on public.task_steps (assignee_id);

-- Las que ya estaban en curso: las tenía su asignado.
update public.tasks set running_by = assignee_id where status = 'en_curso' and running_by is null;

-- ¿Es una tarea "mía"? Asignada, en la lista de varias personas, o con un paso a mi nombre.
create or replace function public.is_task_member(t uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.tasks x
     where x.id = t and (x.assignee_id = public.my_member_id() or public.my_member_id() = any (x.co_assignees))
  ) or exists (
    select 1 from public.task_steps s where s.task_id = t and s.assignee_id = public.my_member_id()
  )
$$;
grant execute on function public.is_task_member(uuid) to authenticated;

create or replace function public.can_edit_task(t uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select public.is_admin() or public.is_task_member(t) or exists (
    select 1 from public.tasks x
     where x.id = t and (x.created_by = public.my_member_id() or x.assignee_id is null)
  )
$$;

drop policy if exists tasks_update on public.tasks;
create policy tasks_update on public.tasks for update to authenticated
  using (public.is_admin() or created_by = public.my_member_id() or assignee_id is null or public.is_task_member(id))
  with check (public.my_member_id() is not null);

-- Al cerrarse la jornada, la tarea en curso queda pausada y sin "quién la tiene".
create or replace function public.pause_tasks_on_shift_end() returns trigger
language plpgsql security definer set search_path = public as $$
declare
  t_at timestamptz := coalesce(new.end_at, now());
begin
  if (old.end_at is null and new.end_at is not null) or (old.deleted_at is null and new.deleted_at is not null) then
    update public.tasks t
       set worked_seconds = t.worked_seconds + greatest(0, extract(epoch from (t_at - t.started_at)))::bigint,
           status = 'pausada', started_at = null, session_shift = null, auto_shift = false, running_by = null
     where t.session_shift = new.id and t.status = 'en_curso';
    update public.task_sessions
       set end_at = t_at, outcome = 'pausada'
     where shift_id = new.id and end_at is null;
  end if;
  return new;
end
$$;

-- El feed de Google Calendar también trae las tareas compartidas y las que tienen un paso tuyo.
create or replace function public.tasks_ics(token text) returns "text/calendar"
language plpgsql stable security definer set search_path = public as $$
declare
  mid uuid;
  buf text := '';
  r record;
  stamp text := to_char(now() at time zone 'utc', 'YYYYMMDD"T"HH24MISS"Z"');
begin
  select id into mid from public.members where calendar_token = token and active and deleted_at is null;
  if mid is null then raise exception 'link inválido'; end if;
  buf := 'BEGIN:VCALENDAR' || chr(13) || chr(10) || 'VERSION:2.0' || chr(13) || chr(10)
      || 'PRODID:-//Fichaje//Tareas//ES' || chr(13) || chr(10) || 'X-WR-CALNAME:Tareas' || chr(13) || chr(10)
      || 'REFRESH-INTERVAL;VALUE=DURATION:PT1H' || chr(13) || chr(10);
  for r in
    select t.* from public.tasks t
     where t.deleted_at is null and t.due_at is not null and t.status <> 'hecha'
       and (t.assignee_id = mid or t.assignee_id is null or mid = any (t.co_assignees)
            or exists (select 1 from public.task_steps s where s.task_id = t.id and s.assignee_id = mid))
       and t.due_at > now() - interval '60 days'
  loop
    buf := buf || 'BEGIN:VEVENT' || chr(13) || chr(10)
      || 'UID:' || r.id || '@fichaje' || chr(13) || chr(10)
      || 'DTSTAMP:' || stamp || chr(13) || chr(10)
      || case when r.all_day
           then 'DTSTART;VALUE=DATE:' || to_char(r.due_at at time zone 'America/Argentina/Buenos_Aires', 'YYYYMMDD') || chr(13) || chr(10)
           else 'DTSTART:' || to_char((r.due_at - interval '30 minutes') at time zone 'utc', 'YYYYMMDD"T"HH24MISS"Z"') || chr(13) || chr(10)
             || 'DTEND:' || to_char(r.due_at at time zone 'utc', 'YYYYMMDD"T"HH24MISS"Z"') || chr(13) || chr(10)
         end
      || 'SUMMARY:' || replace(replace(replace(r.title, '\', '\\'), ',', '\,'), ';', '\;')
           || case when r.assignee_id is null then ' (libre)' else '' end || chr(13) || chr(10)
      || coalesce('DESCRIPTION:' || replace(replace(replace(replace(r.notes, '\', '\\'), ',', '\,'), ';', '\;'), chr(10), '\n') || chr(13) || chr(10), '')
      || 'END:VEVENT' || chr(13) || chr(10);
  end loop;
  return buf || 'END:VCALENDAR' || chr(13) || chr(10);
end
$$;
grant execute on function public.tasks_ics(text) to anon, authenticated;
