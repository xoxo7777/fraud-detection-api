# Fraud Detection API

A production-style, multi-service fraud detection system built with Java Spring Boot, Python Flask, Kafka, PostgreSQL, and Redis.

## Architecture

```
                        ┌──────────────────────────────────────────────────┐
                        │              Docker Compose Network               │
                        │                                                  │
  Client / Payment      │  ┌──────────────────────────────────┐            │
  System ─────────────► │  │      fraud-service (Java)        │            │
  POST /api/v1/fraud/   │  │      Spring Boot 3 · Port 8080   │            │
  score                 │  │                                  │            │
                        │  │  FraudController                 │            │
                        │  │       │                          │            │
                        │  │  FraudScoringService             │            │
                        │  │    ├─ RuleEngineService ──────────────────►  Redis
                        │  │    │    AMOUNT / VELOCITY /      │  velocity  │
                        │  │    │    BLACKLIST rules          │  counters  │
                        │  │    │                             │            │
                        │  │    ├─ MlScoringService ──────────────────►  ml-service
                        │  │    │    CircuitBreaker (R4j)     │  POST      │  (Python)
                        │  │    │    + heuristic fallback     │  /score    │  Port 5000
                        │  │    │                             │            │
                        │  │    └─ FraudCaseRepository ───────────────►  PostgreSQL
                        │  │         JPA / Hibernate         │  persist   │  Port 5432
                        │  │                                  │            │
                        │  │  FraudAlertProducer ─────────────────────►  Kafka
                        │  │  (BLOCKED / FLAGGED alerts)     │  fraud-    │  Port 9092
                        │  │                                  │  alerts    │
                        │  │  TransactionConsumer ◄───────────────────────  Kafka
                        │  │  (async event processing)       │  payment-  │
                        │  └──────────────────────────────────┘  events   │
                        │                                                  │
                        │  ml-service (Python Flask + scikit-learn)        │
                        │  ├─ Trains LogisticRegression on startup         │
                        │  │   Features: amount, hour_of_day,              │
                        │  │            is_foreign_ccy, velocity_count     │
                        │  └─ POST /score → {score, riskLevel}             │
                        │                                                  │
                        └──────────────────────────────────────────────────┘

  Verdict logic:
    BLOCKED  — blacklisted merchant  OR  (ML score ≥ 0.75 AND rules triggered)
    FLAGGED  — any rule triggered  OR  ML score ≥ 0.45
    APPROVED — no rules triggered AND ML score < 0.45
```

## Services

| Service | Technology | Port |
|---|---|---|
| fraud-service | Java 21, Spring Boot 3.2 | 8080 |
| ml-service | Python 3.12, Flask, scikit-learn | 5000 |
| postgres | PostgreSQL 16 | 5432 |
| kafka | Confluent Kafka 7.6 | 9092 / 29092 |
| zookeeper | Confluent Zookeeper 7.6 | 2181 |
| redis | Redis 7 | 6379 |

## Quick Start

### Prerequisites
- Docker 24+ and Docker Compose v2
- 4 GB RAM available to Docker

### Run everything

```bash
cd fraud-detection-api
docker compose up --build
```

The Java service takes ~60 s to start after PostgreSQL and Kafka are healthy.

### Check health

```bash
curl http://localhost:8080/actuator/health
curl http://localhost:5000/health
```

## API Reference

### Score a transaction (synchronous)

```bash
curl -X POST http://localhost:8080/api/v1/fraud/score \
  -H "Content-Type: application/json" \
  -d '{
    "transactionId": "txn-abc-123",
    "accountId":     "acc-42",
    "amount":        9999.99,
    "currency":      "USD",
    "merchantId":    "merch-77",
    "hour":          2
  }'
```

Response:
```json
{
  "caseId":         "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "transactionId":  "txn-abc-123",
  "accountId":      "acc-42",
  "amount":         9999.99,
  "currency":       "USD",
  "rulesTriggered": ["HIGH_AMOUNT"],
  "mlScore":        0.812,
  "finalVerdict":   "BLOCKED",
  "createdAt":      "2026-08-16T10:00:00Z"
}
```

### Retrieve a fraud case

```bash
curl http://localhost:8080/api/v1/fraud/cases/txn-abc-123
```

### Add a fraud rule

```bash
curl -X POST http://localhost:8080/api/v1/fraud/rules \
  -H "Content-Type: application/json" \
  -d '{
    "name":        "HIGH_AMOUNT",
    "description": "Flag transactions over $5000",
    "threshold":   5000.00,
    "ruleType":    "AMOUNT",
    "enabled":     true
  }'
```

### Disable a rule

```bash
curl -X DELETE http://localhost:8080/api/v1/fraud/rules/1
```

### Blacklist a merchant

```bash
curl -X POST http://localhost:8080/api/v1/fraud/blacklist \
  -H "Content-Type: application/json" \
  -d '{"merchantId": "bad-merch-99", "reason": "Chargeback abuse"}'
```

### Publish a payment event to Kafka (async path)

```bash
# Using kafka-console-producer inside the container:
docker exec -it fraud-kafka \
  kafka-console-producer --topic payment-events --bootstrap-server localhost:9092

# Then paste:
{"transactionId":"evt-001","accountId":"acc-1","amount":250.00,"currency":"EUR","merchantId":"m-1","hour":14}
```

## Running Tests

```bash
cd fraud-service
./gradlew test
```

Tests cover:
- AMOUNT rule triggers/non-triggers
- VELOCITY rule with Redis counter mock
- BLACKLIST rule with repository mock
- ML fallback scoring (high/low amount)
- Verdict logic: BLOCKED / FLAGGED / APPROVED
- Alert producer called only for high-risk cases

## Project Structure

```
fraud-detection-api/
├── docker-compose.yml
├── README.md
├── fraud-service/                          # Java Spring Boot
│   ├── build.gradle
│   ├── settings.gradle
│   ├── Dockerfile
│   └── src/
│       ├── main/java/com/jackswn/fraud/
│       │   ├── FraudApplication.java
│       │   ├── config/
│       │   │   ├── KafkaConfig.java
│       │   │   ├── RedisConfig.java
│       │   │   └── ResilienceConfig.java
│       │   ├── controller/FraudController.java
│       │   ├── domain/
│       │   │   ├── BlacklistedMerchant.java
│       │   │   ├── FraudCase.java
│       │   │   └── FraudRule.java
│       │   ├── dto/
│       │   │   ├── BlacklistRequest.java
│       │   │   ├── RuleRequest.java
│       │   │   ├── ScoringRequest.java
│       │   │   └── ScoringResponse.java
│       │   ├── exception/GlobalExceptionHandler.java
│       │   ├── kafka/
│       │   │   ├── FraudAlertProducer.java
│       │   │   └── TransactionConsumer.java
│       │   ├── repository/
│       │   │   ├── BlacklistedMerchantRepository.java
│       │   │   ├── FraudCaseRepository.java
│       │   │   └── FraudRuleRepository.java
│       │   └── service/
│       │       ├── FraudScoringService.java
│       │       ├── MlScoringService.java
│       │       └── RuleEngineService.java
│       ├── main/resources/application.yml
│       └── test/java/com/jackswn/fraud/service/
│           └── FraudScoringServiceTest.java
└── ml-service/                             # Python Flask
    ├── app.py
    ├── requirements.txt
    └── Dockerfile
```

## Design Decisions

- **Resilience4j circuit breaker** wraps the ML service HTTP call. If the ML service becomes unavailable, the circuit opens and scoring falls back to an amount-tier heuristic — fraud detection never goes blind.
- **Redis velocity counter** uses an expiring key (`velocity:<accountId>`) with a 60 s TTL to detect account-level transaction bursts without a persistent store.
- **Kafka dual-topic** design: `payment-events` feeds async scoring; `fraud-alerts` streams high-risk decisions to downstream consumers (e.g., case management systems).
- **Hibernate DDL auto=update** is used for development convenience. In production, replace with Flyway migrations.
- **Logistic regression** was chosen for interpretability and fast startup. The model trains in <1 s on 5 000 synthetic samples and achieves ~0.90 AUC on the test split given the clearly separable synthetic features.
