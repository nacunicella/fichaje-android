-- Mantenimiento de equipos: cada máquina con cada cuánto se revisa.
-- Cuando se acerca la fecha se crea sola la tarea "Revisar: <máquina>", y al terminarla
-- queda anotada la revisión y se calcula la próxima. Se puede correr más de una vez.

create table if not exists public.equipment (
  id          uuid primary key default gen_random_uuid(),
  name        text not null check (length(trim(name)) > 0),
  notes       text,
  every_days  int not null default 30 check (every_days between 1 and 3650),
  last_done   date,
  next_due    date not null default current_date,
  assignee_id uuid references public.members (id) on delete set null, -- quién la revisa (null = libre)
  lead_days   int not null default 3 check (lead_days between 0 and 60),  -- cuántos días antes aparece la tarea
  created_by  uuid references public.members (id) on delete set null,
  created_at  timestamptz not null default now(),
  deleted_at  timestamptz
);

alter table public.tasks add column if not exists equipment_id uuid references public.equipment (id) on delete set null;
create index if not exists tasks_equipment on public.tasks (equipment_id);

drop trigger if exists audit_equipment on public.equipment;
create trigger audit_equipment after insert or update or delete on public.equipment for each row execute function public.audit_row();

alter table public.equipment enable row level security;
drop policy if exists equipment_read on public.equipment;
drop policy if exists equipment_insert on public.equipment;
drop policy if exists equipment_update on public.equipment;
create policy equipment_read on public.equipment for select to authenticated using (public.my_member_id() is not null);
create policy equipment_insert on public.equipment for insert to authenticated
  with check (public.my_member_id() is not null and (created_by = public.my_member_id() or public.is_admin()));
create policy equipment_update on public.equipment for update to authenticated
  using (public.my_member_id() is not null) with check (public.my_member_id() is not null);
grant select, insert, update on public.equipment to authenticated;

-- Crea la tarea de las máquinas a las que les toca revisión (si no tienen una abierta).
create or replace function public.ensure_equipment_tasks() returns int
language plpgsql security definer set search_path = public as $$
declare
  n int := 0;
  e record;
begin
  if public.my_member_id() is null then return 0; end if;
  for e in
    select q.* from public.equipment q
     where q.deleted_at is null
       and q.next_due - q.lead_days <= current_date
       and not exists (select 1 from public.tasks t where t.equipment_id = q.id and t.deleted_at is null and t.status <> 'hecha')
     for update skip locked
  loop
    insert into public.tasks (title, notes, created_by, assignee_id, priority, due_at, all_day, equipment_id, position)
    values ('Revisar: ' || e.name, e.notes, coalesce(e.created_by, public.my_member_id()), e.assignee_id, 'media',
            (e.next_due::timestamp at time zone 'America/Argentina/Buenos_Aires'), true, e.id,
            coalesce((select max(position) from public.tasks), 0) + 1);
    n := n + 1;
  end loop;
  return n;
end
$$;
grant execute on function public.ensure_equipment_tasks() to authenticated;

-- Al terminar la tarea de una máquina, queda anotada la revisión y se calcula la próxima.
create or replace function public.equipment_task_done() returns trigger
language plpgsql security definer set search_path = public as $$
declare
  d date;
begin
  if new.equipment_id is not null and new.status = 'hecha' and old.status is distinct from 'hecha' then
    d := (coalesce(new.done_at, now()) at time zone 'America/Argentina/Buenos_Aires')::date;
    update public.equipment q set last_done = d, next_due = d + q.every_days where q.id = new.equipment_id;
  end if;
  return new;
end
$$;
drop trigger if exists tasks_equipment_done on public.tasks;
create trigger tasks_equipment_done after update on public.tasks for each row execute function public.equipment_task_done();

-- La papelera también vacía máquinas borradas hace más de 30 días.
create or replace function public.purge_trash() returns void
language plpgsql security definer set search_path = public as $$
begin
  delete from public.shifts    where deleted_at < now() - interval '30 days';
  delete from public.payments  where deleted_at < now() - interval '30 days';
  delete from public.tasks     where deleted_at < now() - interval '30 days';
  delete from public.equipment where deleted_at < now() - interval '30 days';
  delete from public.members   where deleted_at < now() - interval '30 days'
    and not exists (select 1 from public.shifts s where s.member_id = members.id)
    and not exists (select 1 from public.payments p where p.member_id = members.id);
end
$$;
