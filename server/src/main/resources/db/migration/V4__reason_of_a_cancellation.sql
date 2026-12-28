-- A cancelled order may say why. It need not have a courier at that moment.
alter table intervention
    alter column courier_id drop not null,
    drop constraint intervention_action_check,
    add constraint intervention_action_check check (action in ('ASSIGN', 'UNASSIGN', 'PIN', 'UNPIN', 'CANCEL')),
    add constraint intervention_courier_check check (courier_id is not null or action = 'CANCEL');
