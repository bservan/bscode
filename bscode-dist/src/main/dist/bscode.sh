#!/bin/sh
# Starts bscode. JavaFX goes on the module path; everything else is loaded by the launcher.
HERE="$(cd "$(dirname "$0")" && pwd)"
exec java ${BSCODE_JAVA_OPTS} \
  --module-path "$HERE/lib/javafx" --add-modules javafx.controls \
  --add-exports javafx.graphics/com.sun.glass.ui=ALL-UNNAMED \
  -Dbscode.home="$HERE" \
  -cp "$HERE/lib/*" dev.bscode.launcher.Main "$@"
