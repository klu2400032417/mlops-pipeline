FROM python:3.11-slim

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir --default-timeout=100 --retries=10 -r requirements.txt

COPY . .

# Create writable mount directories for isolated datasets & versioned model artifacts
RUN mkdir -p /app/data/datasets /app/data/artifacts

EXPOSE 8000
CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000"]
