-- Vencimientos: matafuegos, seguros, VTV, habilitaciones, etc.
-- Unos días antes (los que elijas) aparece sola la tarea "Renovar: <nombre>" con la fecha de vencimiento,
-- y al terminarla se corre la fecha al próximo vencimiento (ej.: un año después). Si no se renueva,
-- queda como resuelto y va a la papelera. Se puede correr más de una vez.

create table if not exists public.deadlines (
  id           uuid primary key default gen_random_uuid(),
  name         text not null check (length(trim(name)) > 0),
  notes        text,
  due_date     date not null,
  renew_months int not null default 12 check (renew_months between 0 and 120), -- 0 = no se renueva
  lead_days    int not null default 15 check (lead_days between 0 and 120),   -- cuántos días antes avisa
  assignee_id  uuid references public.members (id) on delete set null,          -- quién lo renueva (null = libre)
  last_done    date,
  created_by   uuid references public.members (id) on delete set null,
  created_at   timestamptz not null default now(),
  deleted_at   timestamptz
);

alter table public.tasks add column if not exists deadline_id uuid references public.deadlines (id) on delete set null;
create index if not exists tasks_deadline on public.tasks (deadline_id);

drop trigger if exists audit_deadlines on public.deadlines;
create trigger audit_deadlines after insert or update or delete on public.deadlines for each row execute function public.audit_row();

alter table public.deadlines enable row level security;
drop policy if exists deadlines_read on public.deadlines;
drop policy if exists deadlines_insert on public.deadlines;
drop policy if exists deadlines_update on public.deadlines;
create policy deadlines_read on public.deadlines for select to authenticated using (public.my_member_id() is not null);
create policy deadlines_insert on public.deadlines for insert to authenticated
  with check (public.my_member_id() is not null and (created_by = public.my_member_id() or public.is_admin()));
create policy deadlines_update on public.deadlines for update to authenticated
  using (public.my_member_id() is not null) with check (public.my_member_id() is not null);
grant select, insert, update on public.deadlines to authenticated;

-- Crea la tarea de los vencimientos que están por llegar (si no tienen una abierta).
create or replace function public.ensure_deadline_tasks() returns int
language plpgsql security definer set search_path = public as $$
declare
  n int := 0;
  d record;
begin
  if public.my_member_id() is null then return 0; end if;
  for d in
    select q.* from public.deadlines q
     where q.deleted_at is null
       and q.due_date - q.lead_days <= current_date
       and not exists (select 1 from public.tasks t where t.deadline_id = q.id and t.deleted_at is null and t.status <> 'hecha')
     for update skip locked
  loop
    insert into public.tasks (title, notes, created_by, assignee_id, priority, due_at, all_day, deadline_id, position)
    values ('Renovar: ' || d.name, d.notes, coalesce(d.created_by, public.my_member_id()), d.assignee_id, 'alta',
            (d.due_date::timestamp at time zone 'America/Argentina/Buenos_Aires'), true, d.id,
            coalesce((select max(position) from public.tasks), 0) + 1);
    n := n + 1;
  end loop;
  return n;
end
$$;
grant execute on function public.ensure_deadline_tasks() to authenticated;

-- Al terminar la tarea: se anota y se corre al próximo vencimiento (o se archiva si no se renueva).
create or replace function public.deadline_task_done() returns trigger
language plpgsql security definer set search_path = public as $$
declare
  d date;
begin
  if new.deadline_id is not null and new.status = 'hecha' and old.status is distinct from 'hecha' then
    d := (coalesce(new.done_at, now()) at time zone 'America/Argentina/Buenos_Aires')::date;
    update public.deadlines q
       set last_done  = d,
           due_date   = case when q.renew_months > 0
                             -- desde el vencimiento anterior; si ya estaba vencido, desde hoy
                             then (greatest(q.due_date, d) + make_interval(months => q.renew_months))::date
                             else q.due_date end,
           deleted_at = case when q.renew_months > 0 then q.deleted_at else now() end
     where q.id = new.deadline_id;
  end if;
  return new;
end
$$;
drop trigger if exists tasks_deadline_done on public.tasks;
create trigger tasks_deadline_done after update on public.tasks for each row execute function public.deadline_task_done();

-- La papelera también vacía vencimientos borrados hace más de 30 días.
create or replace function public.purge_trash() returns void
language plpgsql security definer set search_path = public as $$
begin
  delete from public.shifts    where deleted_at < now() - interval '30 days';
  delete from public.payments  where deleted_at < now() - interval '30 days';
  delete from public.tasks     where deleted_at < now() - interval '30 days';
  if to_regclass('public.equipment') is not null then
    execute 'delete from public.equipment where deleted_at < now() - interval ''30 days''';
  end if;
  delete from public.deadlines where deleted_at < now() - interval '30 days';
  delete from public.members   where deleted_at < now() - interval '30 days'
    and not exists (select 1 from public.shifts s where s.member_id = members.id)
    and not exists (select 1 from public.payments p where p.member_id = members.id);
end
$$;
