#!/bin/sh
set -eu
/bin/sh "$SRCROOT/validate-origin.sh"
cd "$SRCROOT/.."
case "$CONFIGURATION" in
CloudDev|Rehearsal)
export KOTLIN_FRAMEWORK_BUILD_TYPE=release
exec ./gradlew :composeApp:embedAndSignAppleFrameworkForXcode -PKOTLIN_FRAMEWORK_BUILD_TYPE=release
;;
Debug|Release)
exec ./gradlew :composeApp:embedAndSignAppleFrameworkForXcode
;;
*)
  echo "error: unsupported Xcode configuration" >&2
  exit 1
  ;;
esac
