FROM python:3.12-slim

WORKDIR /app

ENV PYTHONDONTWRITEBYTECODE=1
ENV PYTHONUNBUFFERED=1

COPY requirements.txt .
RUN pip install --no-cache-dir --index-url https://download.pytorch.org/whl/cpu torch==2.5.1 \
  && pip install --no-cache-dir -r requirements.txt
RUN python -c "from transformers import AutoTokenizer, AutoModelForSequenceClassification; AutoTokenizer.from_pretrained('cardiffnlp/twitter-roberta-base-sentiment-latest'); AutoModelForSequenceClassification.from_pretrained('cardiffnlp/twitter-roberta-base-sentiment-latest'); AutoTokenizer.from_pretrained('unitary/toxic-bert'); AutoModelForSequenceClassification.from_pretrained('unitary/toxic-bert')"

COPY app ./app

# Listen on all interfaces inside the container; bind address comes from env at runtime
ENV REPUTATION_SERVICE_HOST=0.0.0.0
ENV REPUTATION_SERVICE_PORT=8000

EXPOSE 8000

HEALTHCHECK --interval=15s --timeout=5s --start-period=10s --retries=3 \
  CMD python -c "import os,urllib.request; p=os.environ.get('REPUTATION_SERVICE_PORT','8000'); urllib.request.urlopen(f'http://127.0.0.1:{p}/health')"

CMD ["sh", "-c", "exec uvicorn app.main:app --host \"$REPUTATION_SERVICE_HOST\" --port \"$REPUTATION_SERVICE_PORT\""]
