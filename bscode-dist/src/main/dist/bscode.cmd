@echo off
rem Starts bscode. JavaFX goes on the module path; everything else is loaded by the launcher.
set HERE=%~dp0
java %BSCODE_JAVA_OPTS% --module-path "%HERE%lib\javafx" --add-modules javafx.controls --add-exports javafx.graphics/com.sun.glass.ui=ALL-UNNAMED -Dbscode.home="%HERE%." -cp "%HERE%lib\*" dev.bscode.launcher.Main %*
