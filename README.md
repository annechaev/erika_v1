# Erika Voice Assistant — MVP

Русский голосовой ассистент: микрофон → **Vosk** (потоково, в JavaFX,
`vosk-model-small-ru-0.22`) → **локальная ИИ (llama.cpp `llama-server`, Gemma 4 E4B QAT)**
@ `127.0.0.1:9931` (принимает текст) → **tiny-voca-ru** (Python, ONNX) @ `localhost:9001`
→ воспроизведение.

Точка передачи в ИИ — только финальная фраза Vosk (`session.finish()`):
частичные гипотезы и аудио/поток в ИИ не уходят. ИИ вызывается по HTTP
(OpenAI-совместимый `POST /v1/chat/completions`, проверка — `GET /health`);
ответ — `choices[0].message.content` (поле `reasoning_content`, если сервер
его отдаёт, игнорируется). Локальный `llama-server` авторизацию не требует:
заголовок `Authorization` не отправляется. TTS вызывается только на
`localhost:9001` по TCP NDJSON (не HTTP). Python — отдельный процесс:
перезапуск Java его не трогает. TTS-сервер по умолчанию запускается в Docker
(`docker-compose.yml`, порт 9001); модель `tiny-voca-ru` при первом запуске
скачивается с Hugging Face и кэшируется в именованном томе `tts_models`
(`TTS_MODEL_DIR=/models`), повторный запуск скачивание пропускает.
Локальная ИИ в `docker-compose.yml` не входит — это отдельный процесс
`llama-server` на `127.0.0.1:9931`. Порты не путать: ИИ — **9931**,
TTS — **9001**.

## Структура

Проект разделён на два независимых подпроекта по технологическому стеку:

```
.
├── javafx/               # Java / JavaFX подпроект (Maven)
│   ├── pom.xml
│   ├── src/              # исходники Java
│   │   └── main/resources/application.yml  # конфигурация (YAML, см. «Конфигурация»)
│   ├── scripts/          # загрузка модели Vosk (download-model.ps1 / .sh)
│   └── models/           # модель Vosk (скачивается скриптами, не хранится в репозитории)
├── python/               # Python подпроект (TTS-сервер)
│   ├── tts_server.py
│   ├── requirements.txt
│   ├── Dockerfile        # образ TTS-сервера (порт 9001)
│   └── .dockerignore
├── docker-compose.yml    # сервис `tts`: порт 9001, том `tts_models`
└── README.md             # этот файл
```

- `javafx/` — всё, что относится к Java/JavaFX: `pom.xml`, `src/`,
  `scripts/` (качают только модель Vosk для Java) и `models/`.
  Результат сборки `javafx/target/` — артефакт сборки, не хранится.
- `python/` — Python-компонент: TTS-сервер `tts_server.py` и его зависимости.
- Платформенно-зависимых обёрток запуска (`.bat`) в проекте нет:
  запуск описывается ниже и выполняется из каталога соответствующего
  подпроекта.

## Запуск

### 1. Локальная ИИ — `llama-server` — терминал 1

Запуск из каталога с `llama-server` (бинарник `llama.cpp`):

```sh
llama-server -m <путь к модели Gemma 4 E4B QAT.gguf> \
  -md <путь к MTP-дрейфте>.gguf \
  --spec-type draft-mtp --alias gemma4-e4b \
  --host 127.0.0.1 --port 9931 \
  -ngl 99 -ngld 99 -c 8192 -ctk q8_0 -ctv f16 -fa off \
  --jinja -b 512 -ub 256 --spec-draft-n-max 2
```

- `-ngl 99 -ngld 99` — слои модели и дрейфтера полностью на GPU
  (GeForce GTX 1650 Ti); `-c 8192` — контекст; `-ctk q8_0 -ctv f16`
  — KV-кэш; `-fa off`, `--jinja` (чат-шаблон модели), `-b 512 -ub 256`
  — размеры батчей; `--spec-draft-n-max 2` — длина шага speculative decoding
  с MTP-дрейфтером.
- `--alias gemma4-e4b` — значение, которое Java-приложение отправляет
  в поле `model` и ожидает в `GET /v1/models` (см. `ai.model` ниже).
- Ключи/авторизация для локального сервера не нужны.

Проверка доступности:

```sh
curl http://127.0.0.1:9931/health        # {"status":"ok"}
curl http://127.0.0.1:9931/v1/models     # содержит "gemma4-e4b"
# Windows (PowerShell): curl.exe http://127.0.0.1:9931/health
curl -X POST http://127.0.0.1:9931/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"gemma4-e4b","messages":[{"role":"user","content":"Привет"}]}'
```

### 2. TTS-сервер (Python) в Docker — терминал 2

Из корня репозитория:

```sh
docker compose up --build
```

Сервис `tts` слушает порт **9001** (`9001:9001`), модель кэшируется в
именованном томе `tts_models` (`TTS_MODEL_DIR=/models`). При первом запуске
модель скачивается — в логах это видно:

```sh
docker compose logs -f tts
# ... Downloading TTS model ...  /  TTS model downloaded successfully
```

При последующих запусках: `TTS model found in cache, skipping download`.
Стоп: `docker compose down` (том с моделью сохраняется).

Локально без Docker (альтернатива):

```sh
cd python
python -m pip install -r requirements.txt
python tts_server.py --preload   # --preload грузит модель сразу
```

### 3. JavaFX-приложение — терминал 3

Сначала (один раз) скачайте модель Vosk (~50 МБ) — из каталога `javafx/`
скрипт сам определяет корень подпроекта и кладёт модель в `javafx/models/`:

```sh
cd javafx
# Windows (PowerShell):
powershell -ExecutionPolicy Bypass -File scripts\download-model.ps1
# Linux/macOS:
./scripts/download-model.sh
```

Затем запустите приложение (команду выполнять из `javafx/` — путь к модели
по умолчанию `models/vosk-model-small-ru-0.22` относительный, от каталога запуска):

```sh
mvn javafx:run
```

#### Альтернативный STT: Sado (опционально, без локальной модели Vosk)

[Sado](https://github.com/Javohir-A/sado) — потоковый STT на Rust для CPU
(модель ~35 МБ на язык, русский `ru`). Запускается sidecar-контейнером и
подключается по WebSocket; Vosk-путь при этом не меняется.

```sh
docker compose up -d sado-stt   # образ ghcr.io/javohir-a/sado, порт 127.0.0.1:7272
```

При первом старте образ сам скачивает модели языков (`SADO_LANGS=uz,ru,en`)
в volume `sado_models`; готовность — `GET /healthz` (healthcheck в compose).
Затем в окне приложения выберите движок **sado** в выпадающем списке
(статус «Sado: connected» сверху) — переключаться можно на лету, без
перезапуска. Переопределить адрес/язык/ключ можно через
`-Dstt.sado-url` / `SADO_URL`, `-Dstt.sado-lang` / `SADO_LANG`,
`-Dstt.sado-api-key` / `SADO_API_KEY`, либо `stt.*` в `application.yml`.

> ⚠️ Потоковый режим Sado на CPU ещё не проверен в реальном времени на
> этой машине: перед регулярным использованием убедитесь, что partial-гипотеза
> обновляется без заметного отставания (RTF < 1). Если отстаёт — вернитесь
> к движку `vosk`.

В окне кнопка «Говорить» запускает **непрерывную сессию диалога** (кнопка
становится «Завершить»). Цикл: «Слушаю…» → потоковое распознавание Vosk
(гипотеза обновляется в реальном времени) → тишина → текст фразы уходит в
локальную ИИ (статус «Ожидание ответа ИИ…») → ответ синтезируется через
TTS («Синтезирую голос (Python)…») → озвучивается («Отвечаю…») → снова
«Слушаю…». Сессия продолжается, пока не нажата кнопка.

Фраза заканчивается по **VAD-тишине по словам**, а не по громкости: если
`Config.SILENCE_MS` (по умолчанию **2000 мс = 2 с**, меняется через
`-Derika.silence.ms` / `ERIKA_SILENCE_MS` в `Config.java`) не пришло ни
одного нового распознанного слова. Таймер не запускается, пока не прозвучало
первое слово, и сбрасывается при каждом изменении гипотезы — поэтому
молчание с начала сессии пустыми репликами не превращается и не отправляется
в ИИ. Захват микрофона при этом не обрывается по RMS-тишине.

Повторный клик «Завершить» останавливает сессию **в любой фазе** — во время
слушания, ожидания ИИ, синтеза или озвучки: захват прерывается, ожидание ИИ
не дожидается, воспроизведение останавливается, статус «Сессия остановлена».
Если ИИ или TTS недоступны, в статусе и логе появляется ошибка, но сессия
не падает — после паузы приложение возвращается к «Слушаю…». Недоступность
микрофона завершает сессию. При старте приложение проверяет доступность и
локальной ИИ (`GET /health`), и TTS (`ping`) и показывает результат в
строках «ИИ (локальная): …» / «TTS: …».

## Управление сессией

Сессия запускается и останавливается только кнопкой: «Говорить» стартует
сессию (`SessionService.start()`), «Завершить» останавливает её в любой
фазе (`SessionService.stop()`), после чего кнопка возвращается в «Говорить».
Фонового прослушивания микрофона нет: после остановки сессии микрофон не
захватывается, пока пользователь не нажмёт «Говорить».

## Конфигурация

Все параметры лежат в одном файле:

```
javafx/src/main/resources/application.yml
```

Файл парсится через snakeyaml (`org.yaml:snakeyaml`) в `Config.java`
(`getResourceAsStream("/application.yml")`, `Yaml.load`). Если файла нет
или он не читается, приложение не падает — используются встроенные
дефолты. Чтобы изменить параметры, отредактируйте этот файл и пересоберите
(`mvn javafx:run` подхватит изменённый ресурс при следующей сборке).

Структура файла (значения по умолчанию):

```yaml
tts:
  schema: http                 # схема URL: http или https (URL собирается из schema+host+port)
  host: localhost              # хост TTS-сервера (TCP NDJSON, не HTTP)
  port: 9001                   # порт TTS-сервера
  timeout-ms: 30000

ai:
  url: http://127.0.0.1:9931   # локальный llama-server (порт 9931, не 9001)
  model: gemma4-e4b            # должен совпадать с --alias в запуске llama-server
  timeout-ms: 60000
  max-tokens: 512              # 256 обрезал ответы Gemma 4 E4B (finish_reason="length")
  temperature: 0.7

stt:
  model-path: models/vosk-model-small-ru-0.22  # относительно javafx/

session:
  silence-ms: 2000             # VAD: 2 с тишины по словам после первого слова

search:
  enabled: true                # false: инструменты не отправляются, поведение как раньше
  backend: duckduckgo          # duckduckgo (без ключа) | exa (нужен search.api-key)
  timeout-ms: 10000            # таймаут запроса поиска
  max-results: 5               # 1–20
  # api-key: ""                # не вписывайте настоящий ключ сюда; только SEARCH_API_KEY
```

Приоритет источников (слева — сильнее): `-D` (системное свойство) >
переменная окружения > `application.yml` > встроенный дефолт в `Config`.

Соответствие ключей YAML ↔ `-D`/env (алиасы сохранены для совместимости):

| YAML | `-D` | env |
|---|---|---|
| `ai.url` | `ai.url` / `glimmer.url` | `AI_URL` / `GLIMMER_URL` |
| `ai.model` | `ai.model` / `glimmer.model` | `AI_MODEL` / `GLIMMER_MODEL` |
| `ai.timeout-ms` | `ai.timeout` / `glimmer.timeout` | `AI_TIMEOUT` / `GLIMMER_TIMEOUT` |
| `ai.max-tokens` | `ai.maxTokens` / `glimmer.maxTokens` | `AI_MAX_TOKENS` / `GLIMMER_MAX_TOKENS` |
| `ai.temperature` | `ai.temperature` / `glimmer.temperature` | `AI_TEMPERATURE` / `GLIMMER_TEMPERATURE` |
| `tts.schema` | `tts.schema` | `TTS_SCHEMA` |
| `tts.host` | `erika.tts.host` / `tts.host` | `ERIKA_TTS_HOST` / `TTS_HOST` |
| `tts.port` | `erika.tts.port` / `tts.port` | `ERIKA_TTS_PORT` / `TTS_PORT` |
| `tts.timeout-ms` | `erika.tts.timeout` | `ERIKA_TTS_TIMEOUT` |
| — (переопределение URL целиком) | `tts.url` | `TTS_URL` |
| `stt.model-path` | `erika.model.path` | `ERIKA_MODEL_PATH` |
| `session.silence-ms` | `erika.silence.ms` | `ERIKA_SILENCE_MS` |
| `search.enabled` | `search.enabled` | `SEARCH_ENABLED` |
| `search.backend` | `search.backend` | `SEARCH_BACKEND` |
| `search.timeout-ms` | `search.timeoutMs` | `SEARCH_TIMEOUT_MS` |
| `search.max-results` | `search.maxResults` | `SEARCH_MAX_RESULTS` |
| `search.api-key` | `search.apiKey` | `SEARCH_API_KEY` |
| `search.browser-cooldown-ms` | `search.browserCooldownMs` | `SEARCH_BROWSER_COOLDOWN_MS` |

TTS: `tts.url` в YAML нет — `Config.ttsUrl()` собирает URL из
`tts.schema` + `tts.host` + `tts.port` (по умолчанию
`http://localhost:9001`). URL целиком всё ещё можно переопределить через
`-Dtts.url` / `TTS_URL` (тогда `ttsHost()`/`ttsPort()` тоже берутся из него);
если переопределения нет, используется собранный из `schema`+`host`+`port`.

Модель Vosk и её расположение не меняются. VAD: таймер тишины
`session.silence-ms` стартует только после первого распознанного слова и
сбрасывается при каждом новом слове; пока слов не было, тишина не
запускает таймер. Публичные методы `Config` (`ttsUrl()`, `aiUrl()`,
`aiModel()`, `modelPath()`, `modelExists()`, `silenceMs()` и др.)
сохраняются — сервисы и клиенты читают параметры только через `Config`.

Переопределить адреса, например:

```sh
# из javafx/
mvn javafx:run -Dai.url=http://127.0.0.1:9931 -Dtts.schema=http -Dtts.host=localhost -Dtts.port=9001
# или (URL целиком, переопределяет schema/host/port):
mvn javafx:run -Dai.url=http://127.0.0.1:9931 -Dtts.url=http://localhost:9001
# или
AI_URL=http://127.0.0.1:9931 TTS_SCHEMA=http TTS_HOST=localhost TTS_PORT=9001 mvn javafx:run
# Windows (PowerShell): $env:AI_URL = "..."; $env:TTS_SCHEMA = "..."; $env:TTS_HOST = "..."; $env:TTS_PORT = "..."; mvn javafx:run
# или правите javafx/src/main/resources/application.yml
```

Локальная ИИ — отдельный процесс `llama-server`: его адрес задаётся только
через `AI_URL`/`-Dai.url` (или алиасы `GLIMMER_URL`/`-Dglimmer.url`), в
`docker-compose.yml` он не входит. Раньше по умолчанию использовался удалённый
`glimmer` на `192.168.10.10:9001`; он больше не дефолт, но при необходимости
его можно вернуть переопределением:

```sh
mvn javafx:run -Dai.url=http://192.168.10.10:9001
```

Секретные данные для ИИ в репозитории не хранятся и через env не
подаются: локальный `llama-server` работает без авторизации, клиент
заголовок `Authorization` не отправляет.

## Интернет-поиск (tool calling)

Модель Gemma 4 E4B (`gemma4-e4b`) через локальный `llama-server`
(`127.0.0.1:9931`) умеет возвращать `tool_calls`, но сама инструменты не
выполняет. Запросы и цикл вызовов инструментов теперь делает **LangChain4j**
(замена рукописного `AiClient`): `OpenAiChatModel` ходит в OpenAI-совместимый
`/v1/chat/completions` (плюс `chat_template_kwargs: {enable_thinking: false}`,
чтобы Gemma 4 не тратила `max_tokens` на рассуждения), а `AiServices` сам
запускает цикл «модель → инструмент → модель». `SessionService` только
вызывает `assistant.chat(text)`; вручную собирается лишь статус
`Ищу в интернете…` (через `SearchTools`).

1. `AiConfig` строит `OpenAiChatModel` из `Config` (`ai.url` + `/v1`,
   `ai.model`, `ai.temperature`, `ai.max-tokens`, `ai.timeout-ms`,
   `ai.debug-log` → логирование запросов/ответов) и интерфейс `Assistant`
   (`String chat(String)`) через `AiServices`.
2. Единственный инструмент — `SearchTools.webSearch(...)`, помеченный
   `@Tool("Search the internet for up-to-date or factual information")` с
   аргументом `@P("Search query")`. Он делегирует в `SearchService`
   (DuckDuckGo/Exa) и форматирует результат для модели. Регистрация
   инструментов — только когда `search.enabled: true`; при `false`
   `AiServices` строится без `.tools()`.
3. Финальный ответ уходит в TTS и воспроизводится. Если поиск недоступен,
   `SearchService` возвращает пустой результат, а сессия не падает.

Новый инструмент добавляется так: метод с `@Tool` (и `@P` на аргументы)
в классе-инструменте + регистрация через `.tools(new …)` в
`AiConfig.assistant(...)`. Цикл вызовов при этом остаётся внутри LangChain4j.

### Бэкенд поиска

По умолчанию — **DuckDuckGo** (без ключа): HTML-парсинг
`html.duckduckgo.com` с запасным вариантом `lite.duckduckgo.com`, URL
разворачиваются из `uddg=`. Для переключения на Exa (требуется ключ):

```sh
SEARCH_BACKEND=exa SEARCH_API_KEY=... mvn javafx:run
# или в application.yml: search.backend: exa, ключ — только через env/-D
```

Ключ задаётся только через `SEARCH_API_KEY` / `-Dsearch.apiKey`, в
`application.yml` и коде не хранится и не логируется. `search.enabled: false`
(или `-Dsearch.enabled=false` / `SEARCH_ENABLED=false`) отключает
инструменты полностью — поведение как до внедрения поиска. Остальные
параметры (`timeout-ms`, `max-results` 1–20) — в секции `search` файла
`application.yml` и таблице соответствий ключей выше.

### Fallback на browser и cooldown

В режиме `search.mode: api` каждый API-ответ логируется со статусом
(`[search] api (duckduckgo) returned HTTP 202`). Любой не-200 статус
(202/429/5xx и т. п.) — не пустой список, а отказ API: запрос повторяется
через browser (`POST {search.browser.url}/search`, по умолчанию
`http://localhost:9002/search`), и включается cooldown на
`search.browser-cooldown-ms` (по умолчанию `3600000` = 1 час): в течение
него все поиски идут только в browser, независимо от `search.mode`, а
после истечения API пробуется снова. Cooldown хранится только в памяти
(`AtomicLong` в `SearchService`) и сбрасывается при перезапуске; активация
и истечение логируются. HTTP 200 с пустым списком результатов fallback
не вызывает. `search.mode: browser` сразу идёт в browser и cooldown не
затрагивает.

### Тесты

`SearchService` покрыт автоматическими тестами на JUnit 5
(`javafx/src/test/java/com/erika/services/SearchServiceTest.java`):
fallback на browser и cooldown проверяются на эмуляциях API и browser-сервера
через JDK `HttpServer` на случайных портах — без реального DuckDuckGo, Exa
или браузера. Сценарии: api 200 (результаты, без cooldown), api 202/429/500
(fallback + cooldown, следующий поиск — сразу в browser), api 200 с пустым
списком (без fallback), `mode: browser` (сразу browser, cooldown не трогается),
истечение cooldown (api пробуется снова). Тестируемость обеспечена
конструктором `SearchService(mode, backend, apiUrl, apiLiteUrl, browserUrl,
cooldownMs, maxResults, timeoutMs)`; конструктор по умолчанию читает `Config`
как раньше.

Запуск:

```powershell
cd javafx
mvn -q test
```

## Исходники

### Архитектура

`App` — только JavaFX-контроллер: строит UI (кнопка Говорить/Завершить,
статусы, лог, живой текст), вызывает `SessionService.start()/stop()` и
отражает состояние через колбэки (`Listener`), гоняя обновления в UI-поток
через `Platform.runLater()`. Вся сессионная логика — в сервисах, которые
не знают про JavaFX.

- `javafx/src/main/java/com/erika/App.java` — JavaFX-контроллер только
- `javafx/src/main/java/com/erika/services/SessionService.java` — цикл диалога:
  захват → Vosk → VAD (2 с тишины по словам после первого слова) → ИИ →
  TTS → воспроизведение → снова слушаю; `Stop` прерывает любую фазу,
  состояние `busy`/активности — здесь
- `javafx/src/main/java/com/erika/ai/AiConfig.java` — LangChain4j:
  `OpenAiChatModel` + `AiServices` (интерфейс `Assistant`), `ping()`
  (`GET /health`)
- `javafx/src/main/java/com/erika/services/TtsService.java` — обёртка над
  `TtsClient` (`ping()`/`synthesize()`)
- `javafx/src/main/java/com/erika/services/AudioService.java` — владение
  `MicrophoneCapture` + `WavPlayer` (захват/воспроизведение, остановка)
- `javafx/src/main/java/com/erika/stt/SttService.java` — Vosk, ленивая загрузка
- `javafx/src/main/java/com/erika/audio/` — захват микрофона (16 кГц, тишина) и PCM-плеер
- `javafx/src/main/java/com/erika/tts/TtsClient.java` — NDJSON/TCP-клиент
- `javafx/src/main/java/com/erika/ai/SearchTools.java` — `@Tool web_search`,
  делегирует в `SearchService`
- `javafx/src/main/java/com/erika/services/SearchService.java` — бэкенды
  поиска (DuckDuckGo/Exa), failures никогда не покидают поиск
- `javafx/src/main/java/com/erika/Config.java` — конфигурация: YAML
  `src/main/resources/application.yml` через snakeyaml, приоритет
  `-D` > env > YAML > дефолт; дефолты: `ai.url` `http://127.0.0.1:9931`,
  TTS `schema`/`host`/`port` `http`/`localhost`/`9001`
  (`ttsUrl()` = `http://localhost:9001`)
- `python/tts_server.py` — TCP-сервер синтеза (ONNX, ленивая загрузка)

Вне MVP: память диалога, потоковая передача аудио. Ответы ИИ (локальный
`llama-server`) уже есть — это основная часть пайплайна.
