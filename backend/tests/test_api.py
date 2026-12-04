"""API 冒烟测试"""

import pytest
from fastapi.testclient import TestClient

from app.main import app


@pytest.fixture(scope="module")
def client():
    with TestClient(app) as test_client:
        yield test_client


def test_health(client):
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json()["status"] == "ok"


def test_register_login_and_chat(client):
    register = client.post(
        "/api/v1/auth/register",
        json={
            "username": "tester",
            "email": "tester@example.com",
            "password": "123456",
        },
    )
    assert register.status_code in (201, 400), register.text

    if register.status_code == 201:
        token = register.json()["access_token"]
    else:
        login = client.post(
            "/api/v1/auth/login",
            json={"username": "tester", "password": "123456"},
        )
        assert login.status_code == 200, login.text
        token = login.json()["access_token"]

    headers = {"Authorization": f"Bearer {token}"}

    me = client.get("/api/v1/auth/me", headers=headers)
    assert me.status_code == 200
    assert me.json()["username"] == "tester"

    chat = client.post(
        "/api/v1/agent/chat",
        headers=headers,
        json={"message": "我想去日本东京，5天，2人，预算2万"},
    )
    assert chat.status_code == 200, chat.text
    payload = chat.json()
    assert payload["message"]
    assert payload["intent"] in ("trip_plan", "spot_query", "budget_query")
