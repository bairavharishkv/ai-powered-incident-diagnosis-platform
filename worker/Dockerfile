FROM python:3.12-slim
WORKDIR /app
COPY worker/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt && useradd --system --uid 10002 pulse && mkdir -p /app/data && chown -R pulse /app
COPY worker/pulse pulse
COPY samples/history.json samples/history.json
USER 10002
CMD ["python","-m","pulse.main"]
