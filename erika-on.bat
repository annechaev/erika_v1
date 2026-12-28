bat
@echo off
setlocal
chcp 65001 >nul

REM ── Пути ────────────────────────────────────────────────────────────────
set "COMPOSE_DIR=%~dp0"
set "LLAMA_EXE=C:\tools\llama-cuda\llama-server.exe"
set "MODEL_MAIN=D:\models\gemma4-4B\gemma-4-E4B-it-q4_0-exact.gguf"
set "MODEL_DRAFT=D:\models\gemma4-4B\gemma-4-E4B-it-qat-assistant-q4_0-exact.gguf"

REM ── 1. Проверка и запуск Docker Desktop ────────────────────────────────
where docker >nul 2>&1
if errorlevel 1 (
    echo [run] Docker CLI not found in PATH. Install Docker Desktop first.
    pause
    exit /b 1
)

docker info >nul 2>&1
if errorlevel 1 (
    echo [run] Docker daemon is not running. Starting Docker Desktop...
    if exist "%ProgramFiles%\Docker\Docker\Docker Desktop.exe" (
        start "" "%ProgramFiles%\Docker\Docker\Docker Desktop.exe"
    ) else (
        echo [run] Docker Desktop executable not found. Start it manually.
        pause
        exit /b 1
    )
    echo [run] Waiting for Docker daemon to become ready...
    :wait_docker
    timeout /t 2 /nobreak >nul
    docker info >nul 2>&1
    if errorlevel 1 goto wait_docker
    echo [run] Docker daemon is ready.
) else (
    echo [run] Docker daemon is already running.
)

REM ── 2. docker compose up -d --build ────────────────────────────────────
echo [run] Starting compose services (tts, browser, search-server)...
pushd "%COMPOSE_DIR%"
docker compose up -d --build
if errorlevel 1 (
    echo [run] docker compose up failed.
    popd
    pause
    exit /b 1
)
popd

REM ── 3. Нативный llama-server в этом же окне (логи видны) ───────────────
echo [run] Starting llama-server (native, logs in this window)...
if not exist "%LLAMA_EXE%" (
    echo [run] llama-server.exe not found at "%LLAMA_EXE%".
    pause
    exit /b 1
)

"%LLAMA_EXE%" ^
  -m "%MODEL_MAIN%" ^
  -md "%MODEL_DRAFT%" ^
  --spec-type draft-mtp ^
  --alias gemma4-e4b ^
  --host 127.0.0.1 --port 9931 ^
  -ngl 99 -ngld 99 ^
  -c 4096 ^
  -ctk q8_0 -ctv f16 ^
  -fa off ^
  --jinja ^
  -b 512 -ub 256 ^
  --spec-draft-n-max 2

REM Если llama-server завершился — не закрываем окно сразу, чтобы увидеть ошибку.
echo.
echo [run] llama-server exited. Press any key to close.
pause >nul
endlocal