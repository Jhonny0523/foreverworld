@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
title Servidor Solo Fabric 26.4 (Cero IA/GPU) - Miscolandia

set "JAVA_BIN=%LOCALAPPDATA%\Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon\bin\java.exe"
if not exist "%JAVA_BIN%" set "JAVA_BIN=C:\Program Files\Java\jdk-26.0.1\bin\java.exe"
if not exist "%JAVA_BIN%" (
  echo [ERROR] No se encontro Java 25/26 para ejecutar Minecraft 26.4 Fabric.
  pause
  exit /b 1
)

if not exist "fabric-server-launch.jar" (
  echo [ERROR] No existe fabric-server-launch.jar en "%cd%".
  pause
  exit /b 1
)

echo ============================================================================
echo [Minecraft Fabric 26.4 - MODO LIVIANO SIN IA / CERO VRAM GPU]
echo Hamachi: 25.45.82.35:10310
echo Corriendo Mega-Mod miscolandia-1.0.0 + Lithium + FerriteCore
echo ^(Aduana, Eventos, Supabase, Fiestas, Certificados y Comandos nativos^)
echo ============================================================================
"%JAVA_BIN%" -Dfile.encoding=UTF-8 -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Xms2G -Xmx6G -jar fabric-server-launch.jar nogui
echo.
echo [Minecraft] Servidor detenido.
pause
