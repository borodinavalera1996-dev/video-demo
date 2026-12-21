FROM maven:3.9-eclipse-temurin-21

RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg python3 python3-venv \
    && rm -rf /var/lib/apt/lists/*

RUN python3 -m venv /opt/stt \
    && /opt/stt/bin/pip install --no-cache-dir faster-whisper "av<19"

WORKDIR /workspace