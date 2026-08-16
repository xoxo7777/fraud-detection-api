"""
Fraud Detection ML Service
--------------------------
Trains a logistic regression model on startup with synthetic data
and serves predictions via a REST API.
"""

import logging
import os
import numpy as np
import pandas as pd
from flask import Flask, jsonify, request
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import StandardScaler
from sklearn.model_selection import train_test_split
from sklearn.metrics import roc_auc_score

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

app = Flask(__name__)

# ---------------------------------------------------------------------------
# Model training on startup
# ---------------------------------------------------------------------------

def generate_training_data(n_samples: int = 5000) -> pd.DataFrame:
    """
    Generate synthetic transaction data with labelled fraud/non-fraud.
    Features:
      - amount          : transaction value in USD
      - hour_of_day     : 0-23
      - is_foreign_ccy  : 1 if not USD, 0 otherwise
      - velocity_count  : number of prior transactions by the same account
                          in the past 60 seconds (simulated)
    """
    rng = np.random.default_rng(42)

    n_fraud = int(n_samples * 0.08)   # ~8% fraud rate
    n_legit = n_samples - n_fraud

    # --- Legitimate transactions ---
    legit_amount        = rng.lognormal(mean=5.5, sigma=1.2, size=n_legit)   # ~$245 median
    legit_hour          = rng.integers(6, 22, size=n_legit)                   # business hours
    legit_foreign       = rng.binomial(1, 0.15, size=n_legit)
    legit_velocity      = rng.integers(0, 4, size=n_legit)
    legit_labels        = np.zeros(n_legit, dtype=int)

    # --- Fraudulent transactions ---
    fraud_amount        = rng.lognormal(mean=7.5, sigma=1.8, size=n_fraud)   # higher amounts
    fraud_hour          = rng.choice(                                           # night-heavy
        np.concatenate([np.arange(0, 5), np.arange(23, 24)]),
        size=n_fraud
    )
    fraud_foreign       = rng.binomial(1, 0.60, size=n_fraud)                 # more foreign
    fraud_velocity      = rng.integers(5, 15, size=n_fraud)                   # rapid-fire
    fraud_labels        = np.ones(n_fraud, dtype=int)

    amounts   = np.concatenate([legit_amount, fraud_amount])
    hours     = np.concatenate([legit_hour, fraud_hour])
    foreign   = np.concatenate([legit_foreign, fraud_foreign])
    velocity  = np.concatenate([legit_velocity, fraud_velocity])
    labels    = np.concatenate([legit_labels, fraud_labels])

    df = pd.DataFrame({
        "amount":         amounts,
        "hour_of_day":    hours,
        "is_foreign_ccy": foreign,
        "velocity_count": velocity,
        "fraud_label":    labels,
    })

    # Shuffle
    return df.sample(frac=1, random_state=42).reset_index(drop=True)


def train_model() -> Pipeline:
    logger.info("Generating training data …")
    df = generate_training_data(n_samples=5000)

    feature_cols = ["amount", "hour_of_day", "is_foreign_ccy", "velocity_count"]
    X = df[feature_cols].values
    y = df["fraud_label"].values

    X_train, X_test, y_train, y_test = train_test_split(
        X, y, test_size=0.2, random_state=42, stratify=y
    )

    pipeline = Pipeline([
        ("scaler", StandardScaler()),
        ("clf",    LogisticRegression(
            C=1.0,
            class_weight="balanced",
            max_iter=500,
            random_state=42,
        )),
    ])

    logger.info("Training logistic regression model …")
    pipeline.fit(X_train, y_train)

    y_prob = pipeline.predict_proba(X_test)[:, 1]
    auc = roc_auc_score(y_test, y_prob)
    logger.info("Model trained. Test AUC = %.4f", auc)

    return pipeline


logger.info("Starting model training …")
MODEL: Pipeline = train_model()
FEATURE_COLS = ["amount", "hour_of_day", "is_foreign_ccy", "velocity_count"]
logger.info("Model ready.")


# ---------------------------------------------------------------------------
# Helper
# ---------------------------------------------------------------------------

def score_to_risk_level(score: float) -> str:
    if score >= 0.70:
        return "HIGH"
    elif score >= 0.40:
        return "MEDIUM"
    return "LOW"


# ---------------------------------------------------------------------------
# Endpoints
# ---------------------------------------------------------------------------

@app.route("/health", methods=["GET"])
def health():
    return jsonify({"status": "UP", "model": "logistic-regression"}), 200


@app.route("/score", methods=["POST"])
def score():
    """
    Expected JSON body:
    {
        "transactionId": "...",
        "accountId":     "...",
        "amount":        1234.56,
        "currency":      "USD",
        "merchantId":    "...",
        "hour":          14
    }
    """
    data = request.get_json(force=True, silent=True)
    if not data:
        return jsonify({"error": "Invalid JSON body"}), 400

    # Validate required fields
    required = ["transactionId", "amount"]
    missing = [f for f in required if f not in data]
    if missing:
        return jsonify({"error": f"Missing fields: {missing}"}), 400

    try:
        amount         = float(data["amount"])
        hour_of_day    = int(data.get("hour", 12))
        currency       = str(data.get("currency", "USD")).upper()
        is_foreign_ccy = 0 if currency == "USD" else 1
        velocity_count = int(data.get("velocityCount", 0))

        features = np.array([[amount, hour_of_day, is_foreign_ccy, velocity_count]])

        fraud_prob = float(MODEL.predict_proba(features)[0, 1])
        risk_level = score_to_risk_level(fraud_prob)

        logger.info(
            "Scored txn=%s amount=%.2f hour=%d foreign=%d vel=%d → score=%.4f risk=%s",
            data["transactionId"], amount, hour_of_day, is_foreign_ccy,
            velocity_count, fraud_prob, risk_level
        )

        return jsonify({
            "transactionId": data["transactionId"],
            "score":         round(fraud_prob, 6),
            "riskLevel":     risk_level,
        }), 200

    except (ValueError, TypeError) as exc:
        logger.warning("Bad request: %s", exc)
        return jsonify({"error": f"Invalid feature values: {exc}"}), 400
    except Exception as exc:
        logger.error("Prediction error: %s", exc, exc_info=True)
        return jsonify({"error": "Internal scoring error"}), 500


# ---------------------------------------------------------------------------
# Entry point
# ---------------------------------------------------------------------------

if __name__ == "__main__":
    port = int(os.environ.get("PORT", 5000))
    app.run(host="0.0.0.0", port=port, debug=False)
