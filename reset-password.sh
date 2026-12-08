#!/usr/bin/env bash
#
# OWASP Faction 2: give an account a new random password.
#
#   ./reset-password.sh            reset "admin"
#   ./reset-password.sh jsmith     reset another account
#
# For a forgotten password or a locked-out account. It works on the database
# directly, so it needs no sign-in. It also clears a lockout from failed
# sign-ins, re-enables the account if it was disabled, and switches it to
# password sign-in if it used SSO, so a broken identity provider can't lock
# every administrator out. Run it from the install directory, with Faction
# running. The new password is printed once and stored nowhere else.

set -euo pipefail
cd "$(dirname "$0")"

USERNAME=${1:-admin}
# install.sh sets this to get just the password back.
QUIET=${FACTION_RESET_QUIET:-0}

[ -n "$(docker compose ps -q db 2>/dev/null)" ] \
  || { echo "The database isn't running. Start Faction first: docker compose up -d" >&2; exit 1; }

# 24 letters and digits, with at least one upper, lower and digit so it passes
# the default password policy.
while :; do
  PASSWORD=$(openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | cut -c1-24)
  [[ ${#PASSWORD} -eq 24 && $PASSWORD =~ [A-Z] && $PASSWORD =~ [a-z] && $PASSWORD =~ [0-9] ]] && break
done

# pgcrypto's bcrypt ($2a$) is the format Faction's BCryptPasswordEncoder stores
# and checks. The username and password reach psql as variables and are quoted
# by it, never spliced into the SQL text. login_option 0 is NATIVE.
RESULT=$(docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -X -q -t -A -v ON_ERROR_STOP=1 -v u="$1" -v pw="$2"' \
  reset "$USERNAME" "$PASSWORD" <<'SQL'
SET client_min_messages = warning;
CREATE EXTENSION IF NOT EXISTS pgcrypto;
WITH target AS (
  SELECT id, disabled_at IS NOT NULL AS was_disabled, login_option <> 0 AS was_sso,
         COALESCE(failed_login_attempts, 0) > 0 OR locked_until IS NOT NULL AS was_locked
  FROM users WHERE username = :'u' AND deleted_at IS NULL
), updated AS (
  UPDATE users SET password = crypt(:'pw', gen_salt('bf', 10)),
                   failed_login_attempts = 0, locked_until = NULL, disabled_at = NULL, login_option = 0
  FROM target WHERE users.id = target.id
  RETURNING target.was_disabled, target.was_sso, target.was_locked
)
SELECT concat_ws(',', 'ok', CASE WHEN was_locked THEN 'unlocked' END,
                 CASE WHEN was_disabled THEN 'enabled' END, CASE WHEN was_sso THEN 'native' END)
FROM updated;
SQL
)

if [ -z "$RESULT" ]; then
  echo "No active account named '${USERNAME}'. (Deleted accounts can't be reset.)" >&2
  exit 1
fi

if [ "$QUIET" = 1 ]; then
  printf '%s\n' "$PASSWORD"
  exit 0
fi

echo "New password for ${USERNAME}: ${PASSWORD}"
[[ $RESULT == *unlocked* ]] && echo "  Cleared the lockout from failed sign-ins."
[[ $RESULT == *enabled* ]]  && echo "  The account was disabled; it's enabled again."
[[ $RESULT == *native* ]]   && echo "  The account used SSO; it now signs in with this password."
echo "Store it somewhere safe. It is not saved anywhere else."
