FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY threatmap_server ./threatmap_server
RUN mkdir /data && chown nobody /data
ENV TM_DATA_DIR=/data TM_PORT=8080
VOLUME /data
EXPOSE 8080
USER nobody
CMD ["python", "-m", "threatmap_server"]
