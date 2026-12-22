from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app


@pytest.fixture
def client(tmp_path):
    settings = Settings(
        db_path=str(tmp_path / "test.db"),
        secret_key="test-secret",
        admin_username="admin",
        admin_password="admin-pass",
        seed_demo=False,
        bcrypt_rounds=4,
    )
    application = create_app(settings)
    with TestClient(application) as test_client:
        yield test_client


def admin_headers(client: TestClient) -> dict[str, str]:
    response = client.post("/api/v1/admin/login", json={"username": "admin", "password": "admin-pass"})
    assert response.status_code == 200, response.text
    token = response.json()["access_token"]
    return {"Authorization": f"Bearer {token}"}
