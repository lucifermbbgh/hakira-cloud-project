import os
from dataclasses import dataclass


@dataclass(frozen=True)
class DbConfig:
    host: str = os.getenv("MARKET_DB_HOST", "127.0.0.1")
    port: int = int(os.getenv("MARKET_DB_PORT", "3307"))
    database: str = os.getenv("MARKET_DB_NAME", "hakira_ledger_dev")
    user: str = os.getenv("MARKET_DB_USER", "root")
    password: str = os.getenv("MARKET_DB_PASSWORD", "root")
