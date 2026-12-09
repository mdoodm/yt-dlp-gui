@echo off
rem Builds YT-DLP GUI with PyInstaller.
rem
rem   build.bat            Folder build (recommended): dist\yt-dlp-GUI\ and dist\yt-dlp-GUI-win64.zip.
rem                        Nothing is unpacked at startup, so antivirus/sandbox reports stay quiet.
rem   build.bat /onefile   Single self-extracting dist\yt-dlp-GUI.exe with yt-dlp bundled inside.
rem
rem Add /nopause to skip the final pause when running from a script.
setlocal
cd /d "%~dp0"
set "ROOT=%~dp0"
set "VENV=%ROOT%.build-venv"
set "ONEFILE="
set "NOPAUSE="
for %%A in (%*) do (
    if /i "%%~A"=="/onefile" set "ONEFILE=1"
    if /i "%%~A"=="/nopause" set "NOPAUSE=1"
)

if not exist "%VENV%\Scripts\python.exe" (
    echo Creating build environment...
    py -3 -m venv "%VENV%" || goto :fail
)

echo Installing / updating PyInstaller...
"%VENV%\Scripts\python.exe" -m pip install --quiet --disable-pip-version-check -r "%ROOT%requirements-build.txt" || goto :fail

if not exist "%ROOT%bin\yt-dlp.exe" (
    echo Downloading yt-dlp.exe...
    if not exist "%ROOT%bin" mkdir "%ROOT%bin"
    curl.exe -L --fail -o "%ROOT%bin\yt-dlp.exe" https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe || goto :fail
)

rem Optional drag and drop support: bundle the prebuilt tkdnd Tcl package if it can be fetched.
rem DND stays empty on failure, so the build just goes without drag and drop.
set "DND="
call :tkdnd
if exist "%ROOT%.build\tkdnd-pkg\tkdnd2.9.5\pkgIndex.tcl" set DND=--add-data "%ROOT%.build\tkdnd-pkg\tkdnd2.9.5;tkdnd\tkdnd2.9.5"

if defined ONEFILE goto :onefile

echo Building folder version...
"%VENV%\Scripts\python.exe" -m PyInstaller --noconfirm --onedir --windowed ^
    --name "yt-dlp-GUI" ^
    --icon "%ROOT%icon.ico" %DND% ^
    --add-data "%ROOT%icon.ico;." ^
    --distpath "%ROOT%dist" --workpath "%ROOT%.build\work-onedir" --specpath "%ROOT%.build" ^
    "%ROOT%yt_dlp_gui.pyw" || goto :fail

rem yt-dlp ships ready to use in bin\, where the app looks first and can update it in place
mkdir "%ROOT%dist\yt-dlp-GUI\bin" 2>nul
copy /y "%ROOT%bin\yt-dlp.exe" "%ROOT%dist\yt-dlp-GUI\bin\" >nul || goto :fail

echo Zipping...
if exist "%ROOT%dist\yt-dlp-GUI-win64.zip" del "%ROOT%dist\yt-dlp-GUI-win64.zip"
"%VENV%\Scripts\python.exe" -c "import shutil; shutil.make_archive(r'%ROOT%dist\yt-dlp-GUI-win64', 'zip', r'%ROOT%dist', 'yt-dlp-GUI')" || goto :fail

echo.
echo SUCCESS: built "%ROOT%dist\yt-dlp-GUI\yt-dlp-GUI.exe"
echo          and   "%ROOT%dist\yt-dlp-GUI-win64.zip"
set "RC=0"
goto :end

:onefile
echo Building single-file version...
"%VENV%\Scripts\python.exe" -m PyInstaller --noconfirm --onefile --windowed ^
    --name "yt-dlp-GUI" ^
    --icon "%ROOT%icon.ico" %DND% ^
    --add-data "%ROOT%bin\yt-dlp.exe;." ^
    --add-data "%ROOT%icon.ico;." ^
    --distpath "%ROOT%dist" --workpath "%ROOT%.build\work-onefile" --specpath "%ROOT%.build" ^
    "%ROOT%yt_dlp_gui.pyw" || goto :fail

echo.
echo SUCCESS: built "%ROOT%dist\yt-dlp-GUI.exe"
set "RC=0"
goto :end

:fail
echo.
echo BUILD FAILED - see the messages above.
set "RC=1"

:end
if not defined NOPAUSE pause
exit /b %RC%

rem ---- Subroutine: download, verify and extract tkdnd into .build\tkdnd-pkg (never fails the build) ----
:tkdnd
set "TKDIR=%ROOT%.build\tkdnd-pkg"
set "TKZIP=%ROOT%.build\tkdnd-2.9.5-windows-tcl8.6-x64.zip"
set "TKSHA=51b1d062985a74151e06ea3a20703b75326161cfc67d35a212fbb409c8fecb67"
if exist "%TKDIR%\tkdnd2.9.5\pkgIndex.tcl" exit /b 0
if not exist "%ROOT%.build" mkdir "%ROOT%.build"
echo Downloading tkdnd for drag and drop...
curl.exe -L --fail -s -o "%TKZIP%" https://github.com/petasis/tkdnd/releases/download/tkdnd-release-test-v2.9.5/tkdnd-2.9.5-windows-tcl8.6-x64.zip || goto :tkdnd_fail
"%VENV%\Scripts\python.exe" -I -c "import hashlib,sys; sys.exit(0 if hashlib.sha256(open(sys.argv[1],'rb').read()).hexdigest()==sys.argv[2] else 1)" "%TKZIP%" %TKSHA% || goto :tkdnd_fail
if exist "%TKDIR%" rmdir /s /q "%TKDIR%"
mkdir "%TKDIR%"
tar -xf "%TKZIP%" -C "%TKDIR%" || goto :tkdnd_fail
if not exist "%TKDIR%\tkdnd2.9.5\pkgIndex.tcl" goto :tkdnd_fail
exit /b 0

:tkdnd_fail
echo NOTE: could not fetch, verify or extract tkdnd - building without drag and drop.
if exist "%TKZIP%" del "%TKZIP%"
if exist "%TKDIR%" rmdir /s /q "%TKDIR%"
exit /b 0
