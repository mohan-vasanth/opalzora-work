-- Pending first-time setup applies only to customers created by the new application.
-- Existing accounts continue to sign in and change passwords as before.
begin;

do $$
begin
  if not exists (select 1 from pg_policies
                  where schemaname = 'liveview' and tablename = 'profiles' and policyname = 'profiles_backend_only') then
    raise exception 'Apply the Live View schema and security migrations before customer account setup.';
  end if;
end $$;

alter table liveview.profiles
  add column username text collate "C",
  add column must_complete_account_setup boolean not null default false,
  add column temporary_password_verifier text,
  add column setup_password_verifier text,
  add column setup_session_hash bytea,
  add column setup_session_expires_at timestamptz,
  add constraint profiles_customer_username_format
    check (username is null or (role = 'CUSTOMER' and username ~ '^[a-z0-9][a-z0-9._-]{1,30}[a-z0-9]$')),
  add constraint profiles_pending_setup_requires_password_change
    check (not must_complete_account_setup or (role = 'CUSTOMER' and must_change_password)),
  add constraint profiles_temporary_verifier_only_during_setup
    check ((temporary_password_verifier is not null) = must_complete_account_setup),
  add constraint profiles_setup_verifier_only_during_reservation
    check ((setup_password_verifier is not null) = (must_complete_account_setup and username is not null)),
  add constraint profiles_setup_session_only_during_setup
    check ((setup_session_hash is null) = (setup_session_expires_at is null)
       and (setup_session_hash is null or (is_active and must_complete_account_setup and octet_length(setup_session_hash) = 32)));

-- Password verifiers are salted hashes. The setup session stores only a digest of a random token.
-- Activation clears all three in the same transaction that makes the reserved username usable.

create unique index profiles_username_uq on liveview.profiles (username) where username is not null;
create unique index profiles_setup_session_hash_uq on liveview.profiles (setup_session_hash) where setup_session_hash is not null;

commit;
