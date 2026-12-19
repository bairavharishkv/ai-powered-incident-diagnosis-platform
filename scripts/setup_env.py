"""Generate local-only credentials without overwriting an existing .env."""
from pathlib import Path
import os
import secrets

root = Path(__file__).resolve().parents[1]
lines = (root / ".env.example").read_text().splitlines()
keys = {"JWT_SECRET", "OPERATOR_PASSWORD", "REVIEWER_PASSWORD", "BETA_PASSWORD"}
out = [f"{line.split('=', 1)[0]}={secrets.token_urlsafe(36)}"
       if line.split("=", 1)[0] in keys else line for line in lines]
with os.fdopen(os.open(root / ".env", os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as f:
    f.write("\n".join(out) + "\n")
print("Created .env. Keep its passwords private and never commit it.")
