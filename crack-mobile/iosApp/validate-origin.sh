#!/bin/sh
# Invoked before the shared framework task. Keep in sync with ApiTarget in :data.
set -eu
export LC_ALL=C
fail() {
    echo "error: Invalid Crack app identifier or API origin. Debug uses local HTTP. Release requires a bare HTTPS hostname in CRACK_PROD_ORIGIN." >&2
    exit 1
}
url=${CRACK_ORIGIN:-}
case "$url" in
    *[!a-z0-9.:/-]*) fail ;;
esac
case "$CONFIGURATION:$PRODUCT_BUNDLE_IDENTIFIER" in
    Debug:app.crack.mobile.dev)
        printf '%s\n' "$url" | grep -Eq '^http://(localhost|127\.0\.0\.1|10\.0\.2\.2):[1-9][0-9]{0,4}$' || fail
        [ "${url##*:}" -le 65535 ] || fail
        ;;
    Release:app.crack.mobile)
        [ "${#url}" -le 261 ] || fail
        printf '%s\n' "$url" | grep -Eq '^https://([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$' || fail
        case "${url##*.}" in invalid|localhost|local|test|example|internal) fail ;; esac
        ;;
    *) fail ;;
esac
