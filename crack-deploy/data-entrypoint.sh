#!/bin/sh
# The root entrypoint copies only this service's identity into tmpfs, then drops privileges.
set -eu
case "$1" in
    postgres) user=postgres ;;
    redis-server) user=redis ;;
    *) exit 2 ;;
esac
cp /run/identity/server.pem /run/tls/server.pem
cp /run/identity/server.key /run/tls/server.key
if [ "$user" = redis ]; then
    # Only the channel layer and PING use Redis. Disallow admin and unrelated keys.
    case "$REDISCLI_AUTH" in ''|*[!a-f0-9]*) exit 2 ;; esac
    printf 'user default reset on >%s ~crack_prod* +auth +hello +client|setinfo +ping +multi +exec +discard +eval +del +expire +zadd +zcount +zpopmin +bzpopmin +zrange +zrem +zremrangebyscore\n' "$REDISCLI_AUTH" > /run/tls/redis.conf
else
    cp /run/pg_hba.conf /run/tls/pg_hba.conf
fi
chmod 600 /run/tls/*
chown "$user" /run/tls/*
exec docker-entrypoint.sh "$@"
