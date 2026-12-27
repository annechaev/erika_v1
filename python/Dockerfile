FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    TTS_MODEL_DIR=/models \
    TTS_HOST=0.0.0.0 \
    TTS_PORT=9001

# soundfile (extra "onnx") линкуется с системной libsndfile1.
# ffmpeg не нужен: синтез идёт через onnxruntime, PCM отдаётся сырым.
RUN apt-get update \
    && apt-get install -y --no-install-recommends libsndfile1 \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY tts_server.py ./

RUN mkdir -p /models

EXPOSE 9001

CMD ["python", "tts_server.py", "--host", "0.0.0.0", "--port", "9001", "--preload"]
