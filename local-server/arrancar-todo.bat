@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
title Servidor Forever World Fabric 26.4 - Miscolandia

set "JAVA_BIN=%LOCALAPPDATA%\Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon\bin\java.exe"
if not exist "%JAVA_BIN%" set "JAVA_BIN=C:\Program Files\Java\jdk-26.0.1\bin\java.exe"
if not exist "%JAVA_BIN%" (
  echo [ERROR] No se encontro Java 25/26 para ejecutar Minecraft 26.4 Fabric.
  pause
  exit /b 1
)

set "LAUNCH_JAR=fabric-server-launch.jar"
if not exist "%LAUNCH_JAR%" (
  echo [AVISO] No existe fabric-server-launch.jar; usando server.jar vanilla...
  set "LAUNCH_JAR=server.jar"
)
if not exist "%LAUNCH_JAR%" (
  echo [ERROR] No existe ni fabric-server-launch.jar ni server.jar.
  pause
  exit /b 1
)

if not exist "world\level.dat" (
  echo ============================================================================
  echo [!] No se encontro world\level.dat en "%cd%"
  echo Copia primero tu carpeta de partida aqui como "world\"
  echo o presiona ENTER solo si quieres crear un mundo vacio nuevo...
  echo ============================================================================
  pause >nul
)

where ollama >nul 2>&1
if %errorlevel%==0 (
  curl.exe -s http://127.0.0.1:11434/api/tags >nul 2>&1
  if errorlevel 1 (
    echo [Ollama] Iniciando servicio Ollama en segundo plano...
    start "Ollama Serve" /min cmd /c "ollama serve"
    timeout /t 2 >nul
  )
)

echo [Bot IA] Iniciando NPCs IA opcionales (modo coexistencia Fabric)...
start "Moderador IA Miscolandia" cmd /k "cd /d "%~dp0" && node bot\moderator.mjs"

echo ============================================================================
echo [Minecraft Fabric 26.4] Direccion Hamachi para conectarse: 25.45.82.35:10310
echo [Minecraft Fabric 26.4] Iniciando %LAUNCH_JAR% (Mega-Mod + Lithium + FerriteCore)...
echo ============================================================================
"%JAVA_BIN%" -Dfile.encoding=UTF-8 -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Xms2G -Xmx6G -jar "%LAUNCH_JAR%" nogui
echo.
echo [Minecraft] Servidor detenido. Puedes cerrar la ventana "Moderador IA Miscolandia".
pause
