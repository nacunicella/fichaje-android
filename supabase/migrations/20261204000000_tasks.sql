-- Fichaje: Tareas.
-- Se aplica una vez en el SQL Editor de Supabase. Es seguro correrlo dos veces.
-- Tablas nuevas: tasks, task_steps, task_sessions, task_comments.
-- Además: espacio para fotos (Storage) y link de calendario (Google Calendar).

-- ---------------------------------------------------------------- tablas

create table if not exists public.tasks (
  id             uuid primary key default gen_random_uuid(),
  title          text not null check (length(trim(title)) > 0),
  notes          text,
  created_by     uuid references public.members (id) on delete set null,
  assignee_id    uuid references public.members (id) on delete set null, -- null = libre, la toma quien la empiece
  status         text not null default 'por_hacer' check (status in ('por_hacer', 'en_curso', 'pausada', 'hecha')),
  priority       text not null default 'media' check (priority in ('baja', 'media', 'alta')),
  due_at         timestamptz,
  all_day        boolean not null default false,   -- vence a fin del día
  remind_minutes int check (remind_minutes is null or remind_minutes > 0),
  repeat         text not null default 'none' check (repeat in ('none', 'daily', 'weekly', 'monthly')),
  position       double precision not null default 0, -- orden a mano
  worked_seconds bigint not null default 0,          -- tiempo de las sesiones ya cerradas
  started_at     timestamptz,                        -- inicio de la sesión en curso
  session_shift  uuid references public.shifts (id) on delete set null,
  auto_shift     boolean not null default false,     -- la jornada la prendió esta tarea
  done_at        timestamptz,
  done_by        uuid references public.members (id) on delete set null,
  created_at     timestamptz not null default now(),
  deleted_at     timestamptz
);
create index if not exists tasks_due on public.tasks (due_at);
create index if not exists tasks_assignee on public.tasks (assignee_id, status);

create table if not exists public.task_steps (
  id       uuid primary key default gen_random_uuid(),
  task_id  uuid not null references public.tasks (id) on delete cascade,
  text     text not null,
  done     boolean not null default false,
  position int not null default 0
);
create index if not exists task_steps_task on public.task_steps (task_id);

-- Cada vez que alguien trabaja en una tarea. Así cada jornada sabe qué tareas se hicieron.
create table if not exists public.task_sessions (
  id        uuid primary key default gen_random_uuid(),
  task_id   uuid not null references public.tasks (id) on delete cascade,
  member_id uuid not null references public.members (id) on delete cascade,
  shift_id  uuid references public.shifts (id) on delete set null,
  start_at  timestamptz not null default now(),
  end_at    timestamptz,
  outcome   text check (outcome in ('pausada', 'hecha'))
);
create index if not exists task_sessions_shift on public.task_sessions (shift_id);
create index if not exists task_sessions_task on public.task_sessions (task_id);

create table if not exists public.task_comments (
  id         uuid primary key default gen_random_uuid(),
  task_id    uuid not null references public.tasks (id) on delete cascade,
  member_id  uuid references public.members (id) on delete set null,
  text       text,
  photo_path text,           -- ruta en el bucket task-photos
  created_at timestamptz not null default now(),
  check (coalesce(trim(text), '') <> '' or photo_path is not null)
);
create index if not exists task_comments_task on public.task_comments (task_id, created_at);

-- ---------------------------------------------------------------- auditoría

create or replace function public.audit_row() returns trigger
language plpgsql security definer set search_path = public as $$
declare
  n jsonb := case when tg_op = 'DELETE' then null else to_jsonb(new) end;
  o jsonb := case when tg_op = 'INSERT' then null else to_jsonb(old) end;
  mid uuid;
begin
  if tg_op = 'UPDATE' and n = o then
    return new;
  end if;
  mid := case tg_table_name
    when 'members'  then coalesce(n ->> 'id', o ->> 'id')::uuid
    when 'shifts'   then coalesce(n ->> 'member_id', o ->> 'member_id')::uuid
    when 'payments' then coalesce(n ->> 'member_id', o ->> 'member_id')::uuid
    when 'pauses'   then (select s.member_id from public.shifts s where s.id = coalesce(n ->> 'shift_id', o ->> 'shift_id')::uuid)
    when 'tasks'    then coalesce(n ->> 'assignee_id', o ->> 'assignee_id', n ->> 'created_by', o ->> 'created_by')::uuid
    else null
  end;
  insert into public.audit_log (actor_user, actor_member, table_name, action, row_id, member_id, old_data, new_data)
  values (auth.uid(), public.my_member_id(), tg_table_name, lower(tg_op), coalesce(n ->> 'id', o ->> 'id'), mid, o, n);
  return coalesce(new, old);
end
$$;

drop trigger if exists audit_tasks on public.tasks;
create trigger audit_tasks after insert or update or delete on public.tasks for each row execute function public.audit_row();

-- ---------------------------------------------------------------- jornada que se cierra

-- Si una jornada se termina (desde Hoy, el widget o la notificación) o va a la papelera,
-- las tareas que estaban en curso en ella quedan pausadas con su tiempo guardado.
create or replace function public.pause_tasks_on_shift_end() returns trigger
language plpgsql security definer set search_path = public as $$
declare
  t_at timestamptz := coalesce(new.end_at, now());
begin
  if (old.end_at is null and new.end_at is not null) or (old.deleted_at is null and new.deleted_at is not null) then
    update public.tasks t
       set worked_seconds = t.worked_seconds + greatest(0, extract(epoch from (t_at - t.started_at)))::bigint,
           status = 'pausada', started_at = null, session_shift = null, auto_shift = false
     where t.session_shift = new.id and t.status = 'en_curso';
    update public.task_sessions
       set end_at = t_at, outcome = 'pausada'
     where shift_id = new.id and end_at is null;
  end if;
  return new;
end
$$;

drop trigger if exists shifts_pause_tasks on public.shifts;
create trigger shifts_pause_tasks after update on public.shifts for each row execute function public.pause_tasks_on_shift_end();

-- ---------------------------------------------------------------- RLS

alter table public.tasks         enable row level security;
alter table public.task_steps    enable row level security;
alter table public.task_sessions enable row level security;
alter table public.task_comments enable row level security;

-- ¿Puedo cambiar esta tarea? El admin, quien la creó, a quien está asignada, o cualquiera si está libre.
create or replace function public.can_edit_task(t uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select public.is_admin() or exists (
    select 1 from public.tasks x
     where x.id = t and (x.created_by = public.my_member_id() or x.assignee_id = public.my_member_id() or x.assignee_id is null)
  )
$$;

drop policy if exists tasks_read on public.tasks;
drop policy if exists tasks_insert on public.tasks;
drop policy if exists tasks_update on public.tasks;
create policy tasks_read on public.tasks for select to authenticated using (public.my_member_id() is not null);
create policy tasks_insert on public.tasks for insert to authenticated
  with check (public.my_member_id() is not null and (created_by = public.my_member_id() or public.is_admin()));
-- Se puede tomar una tarea libre (pasa a ser tuya) y soltar una tuya (vuelve a libre).
create policy tasks_update on public.tasks for update to authenticated
  using (public.is_admin() or created_by = public.my_member_id() or assignee_id = public.my_member_id() or assignee_id is null)
  with check (public.my_member_id() is not null);

drop policy if exists task_steps_read on public.task_steps;
drop policy if exists task_steps_write on public.task_steps;
create policy task_steps_read on public.task_steps for select to authenticated using (public.my_member_id() is not null);
create policy task_steps_write on public.task_steps for all to authenticated
  using (public.can_edit_task(task_id)) with check (public.can_edit_task(task_id));

drop policy if exists task_sessions_read on public.task_sessions;
drop policy if exists task_sessions_write on public.task_sessions;
create policy task_sessions_read on public.task_sessions for select to authenticated using (public.my_member_id() is not null);
create policy task_sessions_write on public.task_sessions for all to authenticated
  using (member_id = public.my_member_id() or public.is_admin())
  with check (member_id = public.my_member_id() or public.is_admin());

drop policy if exists task_comments_read on public.task_comments;
drop policy if exists task_comments_insert on public.task_comments;
drop policy if exists task_comments_delete on public.task_comments;
create policy task_comments_read on public.task_comments for select to authenticated using (public.my_member_id() is not null);
create policy task_comments_insert on public.task_comments for insert to authenticated with check (member_id = public.my_member_id());
create policy task_comments_delete on public.task_comments for delete to authenticated using (member_id = public.my_member_id() or public.is_admin());

grant select, insert, update on public.tasks to authenticated;
grant select, insert, update, delete on public.task_steps, public.task_sessions to authenticated;
grant select, insert, delete on public.task_comments to authenticated;
grant execute on function public.can_edit_task(uuid) to authenticated;

-- La papelera también limpia tareas de más de 30 días.
create or replace function public.purge_trash() returns void
language plpgsql security definer set search_path = public as $$
begin
  delete from public.shifts   where deleted_at < now() - interval '30 days';
  delete from public.payments where deleted_at < now() - interval '30 days';
  delete from public.tasks    where deleted_at < now() - interval '30 days';
  delete from public.members  where deleted_at < now() - interval '30 days'
    and not exists (select 1 from public.shifts s where s.member_id = members.id)
    and not exists (select 1 from public.payments p where p.member_id = members.id);
end
$$;

-- ---------------------------------------------------------------- fotos

insert into storage.buckets (id, name, public)
values ('task-photos', 'task-photos', false)
on conflict (id) do nothing;

drop policy if exists task_photos_read on storage.objects;
drop policy if exists task_photos_insert on storage.objects;
drop policy if exists task_photos_delete on storage.objects;
create policy task_photos_read on storage.objects for select to authenticated
  using (bucket_id = 'task-photos' and public.my_member_id() is not null);
create policy task_photos_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'task-photos' and public.my_member_id() is not null);
create policy task_photos_delete on storage.objects for delete to authenticated
  using (bucket_id = 'task-photos' and (owner = auth.uid() or public.is_admin()));

-- ---------------------------------------------------------------- link de calendario

-- Cada integrante tiene un código secreto para suscribir sus tareas en Google Calendar.
alter table public.members add column if not exists calendar_token text unique;

create or replace function public.my_calendar_token() returns text
language plpgsql security definer set search_path = public as $$
declare
  tok text;
begin
  select calendar_token into tok from public.members where id = public.my_member_id();
  if tok is null then
    tok := replace(gen_random_uuid()::text, '-', '') || replace(gen_random_uuid()::text, '-', '');
    update public.members set calendar_token = tok where id = public.my_member_id();
  end if;
  return tok;
end
$$;
grant execute on function public.my_calendar_token() to authenticated;

-- El feed .ics: las tareas asignadas a esa persona y las libres, con fecha.
do $$ begin
  create domain "text/calendar" as text;
exception when duplicate_object then null;
end $$;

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
       and (t.assignee_id = mid or t.assignee_id is null)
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
