# PageKeeper Sync — tiny, dependency-free sync server (Python stdlib only).
FROM python:3.12-slim

# Run as a non-root user and keep the library on a mounted volume.
RUN useradd --create-home --uid 10001 pk
WORKDIR /app

COPY server.py /app/server.py

ENV PAGEKEEPER_DATA=/data \
    PAGEKEEPER_PORT=8000 \
    PAGEKEEPER_HOST=0.0.0.0

RUN mkdir -p /data && chown -R pk:pk /data /app
USER pk
VOLUME ["/data"]
EXPOSE 8000

# PAGEKEEPER_TOKEN must be supplied at run time (-e PAGEKEEPER_TOKEN=...).
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8000/health').status==200 else 1)" || exit 1

CMD ["python", "/app/server.py"]
