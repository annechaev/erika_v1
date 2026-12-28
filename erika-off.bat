@echo off
setlocal
chcp 65001 >nul

REM ── Пути ────────────────────────────────────────────────────────────────
set "COMPOSE_DIR=%~dp0"
set "LLAMA_EXE_NAME=llama-server.exe"

REM ── 1. Остановка нативного llama-server (не критично, если не запущен) ──
echo [stop] Stopping native llama-server...
taskkill /F /IM "%LLAMA_EXE_NAME%" >nul 2>&1
if errorlevel 1 (
    echo [stop] llama-server.exe is not running. Continuing to compose down.
) else (
    echo [stop] llama-server.exe stopped.
)

REM ── 2. Проверка Docker CLI ─────────────────────────────────────────────
where docker >nul 2>&1
if errorlevel 1 (
    echo [stop] ERROR: Docker CLI not found in PATH.
    goto :done
)

REM ── 3. Проверка Docker daemon ──────────────────────────────────────────
echo [stop] Checking Docker daemon...
docker info >nul 2>&1
if errorlevel 1 (
    echo [stop] ERROR: Docker daemon is not reachable.
    echo [stop] Try: docker info
    echo [stop] If it fails, Docker Desktop may not be fully started, or WSL2 is unhealthy.
    goto :done
)

REM ── 4. docker compose down (всегда, если демон доступен) ───────────────
echo [stop] Stopping compose services (tts, browser, search-server)...
pushd "%COMPOSE_DIR%"
docker compose down
if errorlevel 1 (
    echo [stop] ERROR: docker compose down failed. See output above.
) else (
    echo [stop] Compose services stopped.
)
popd

:done
echo.
echo [stop] Done. Press any key to close.
pause >nul
endlocal