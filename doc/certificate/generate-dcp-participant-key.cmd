@echo off
setlocal

if "%~3"=="" (
    echo Usage: set DCP_KEYSTORE_PASSWORD=... ^& %~nx0 ^<participant-context-id^> ^<keystore-path^> ^<alias-prefix^> 1>&2
    echo Example: %~nx0 tenant-a C:\secure\dcp\connector-signing.p12 dsptrueconnector 1>&2
    exit /b 2
)

if not defined DCP_KEYSTORE_PASSWORD (
    echo ERROR: Set DCP_KEYSTORE_PASSWORD from a secret store before running this script. 1>&2
    exit /b 1
)

where keytool >nul 2>&1
if errorlevel 1 (
    echo ERROR: keytool was not found; install a Java JDK. 1>&2
    exit /b 1
)

set "PARTICIPANT_CONTEXT_ID=%~1"
set "KEYSTORE_PATH=%~2"
set "ALIAS_PREFIX=%~3"
set "ALIAS_SUFFIX="
for /f "usebackq delims=" %%A in (`powershell -NoProfile -Command "[BitConverter]::ToString([Text.Encoding]::UTF8.GetBytes('%PARTICIPANT_CONTEXT_ID%')).Replace('-','').ToLowerInvariant()"`) do set "ALIAS_SUFFIX=%%A"

if "%ALIAS_SUFFIX%"=="" (
    echo ERROR: Could not encode participant context ID. 1>&2
    exit /b 1
)

set "KEY_ALIAS=%ALIAS_PREFIX%-%ALIAS_SUFFIX%"
for %%D in ("%KEYSTORE_PATH%") do if not exist "%%~dpD" mkdir "%%~dpD"

keytool -list -keystore "%KEYSTORE_PATH%" -storetype PKCS12 -storepass:env DCP_KEYSTORE_PASSWORD -alias "%KEY_ALIAS%" >nul 2>&1
if not errorlevel 1 (
    echo ERROR: alias "%KEY_ALIAS%" already exists in "%KEYSTORE_PATH%"; refusing to replace it. 1>&2
    exit /b 1
)

keytool -genkeypair ^
    -alias "%KEY_ALIAS%" ^
    -keyalg EC ^
    -groupname secp256r1 ^
    -sigalg SHA256withECDSA ^
    -validity 3650 ^
    -keystore "%KEYSTORE_PATH%" ^
    -storetype PKCS12 ^
    -storepass:env DCP_KEYSTORE_PASSWORD ^
    -keypass:env DCP_KEYSTORE_PASSWORD ^
    -dname "CN=%PARTICIPANT_CONTEXT_ID%, OU=DCP" ^
    -ext KeyUsage:critical=digitalSignature ^
    -noprompt
if errorlevel 1 (
    echo ERROR: Failed to create DCP signing key. 1>&2
    exit /b 1
)

echo Created DCP signing-key alias "%KEY_ALIAS%" in "%KEYSTORE_PATH%".
