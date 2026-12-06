@echo off
setlocal EnableExtensions
title Gradle Debug Builder

rem Always run from the folder containing this BAT file.
pushd "%~dp0" >nul 2>&1
if errorlevel 1 goto PATH_ERROR

set "ROOT=%CD%"
set "WRAPPER=%ROOT%\gradlew.bat"
set "APKDIR=%ROOT%\app\build\outputs\apk\debug"

if not exist "%WRAPPER%" goto WRAPPER_ERROR

:MENU
cls
echo.
echo ============================================================
echo                 GRADLE DEBUG BUILDER
echo ============================================================
echo.
echo Project: "%ROOT%"
echo Command: gradlew.bat assembleDebug
echo.
echo ------------------------------------------------------------
echo   [1] Build Debug APK
echo   [2] Open APK output folder
echo   [3] Gradle clean
echo   [4] Exit
echo ------------------------------------------------------------
echo.
set "CHOICE="
set /p "CHOICE=Select [1-4]: "

if "%CHOICE%"=="1" goto BUILD
if "%CHOICE%"=="2" goto OPEN_APK
if "%CHOICE%"=="3" goto CLEAN
if "%CHOICE%"=="4" goto EXIT_SCRIPT
goto MENU

:BUILD
cls
echo.
echo ============================================================
echo                    BUILDING DEBUG APK
echo ============================================================
echo.
echo Project: "%ROOT%"
echo Started: %DATE% %TIME%
echo.
call "%WRAPPER%" assembleDebug
set "RESULT=%ERRORLEVEL%"
echo.
echo ------------------------------------------------------------
if not "%RESULT%"=="0" goto BUILD_FAILED

echo BUILD SUCCESSFUL
echo.
if exist "%APKDIR%" goto APK_FOUND
echo APK output folder was not found at the default location.
goto BUILD_END

:APK_FOUND
echo APK output folder: "%APKDIR%"
dir /b "%APKDIR%\*.apk" 2>nul
goto BUILD_END

:BUILD_FAILED
echo BUILD FAILED. Exit code: %RESULT%

:BUILD_END
echo.
echo Finished: %DATE% %TIME%
echo.
pause
goto MENU

:CLEAN
cls
echo.
echo ============================================================
echo                       GRADLE CLEAN
echo ============================================================
echo.
call "%WRAPPER%" clean
set "RESULT=%ERRORLEVEL%"
echo.
if not "%RESULT%"=="0" goto CLEAN_FAILED
echo CLEAN SUCCESSFUL
goto CLEAN_END

:CLEAN_FAILED
echo CLEAN FAILED. Exit code: %RESULT%

:CLEAN_END
echo.
pause
goto MENU

:OPEN_APK
if not exist "%APKDIR%" goto APK_FOLDER_MISSING
start "" explorer.exe "%APKDIR%"
goto MENU

:APK_FOLDER_MISSING
echo.
echo APK output folder does not exist yet. Build the project first.
echo.
pause
goto MENU

:WRAPPER_ERROR
echo.
echo ERROR: gradlew.bat was not found.
echo Put this BAT file in the Android project root, next to gradlew.bat.
echo.
echo Current folder: "%ROOT%"
pause
goto EXIT_SCRIPT

:PATH_ERROR
echo ERROR: Could not access the folder containing this BAT file.
pause
goto EXIT_SCRIPT

:EXIT_SCRIPT
popd
endlocal
exit /b
