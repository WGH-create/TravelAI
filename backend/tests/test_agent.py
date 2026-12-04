"""Agent 相关单元测试"""

import asyncio

import pytest

from app.agent.nodes import detect_intent
from app.agent.planner import build_structured_plan
from app.agent.state import IntentType
from app.agent.tools.route_tools import RouteOptimizer
from app.llm.client import MockLLMClient


def _spots():
    return [
        {
            "id": f"spot-{index}",
            "name": name,
            "category": category,
            "description": f"{name} 的简介",
            "rating": 4.5,
            "recommend_duration": 120,
            "latitude": 35.70 + index * 0.01,
            "longitude": 139.70 + index * 0.01,
            "address": "东京",
            "ticket_info": {"price": 500},
        }
        for index, (name, category) in enumerate(
            [("浅草寺", "寺庙"), ("东京塔", "地标"), ("上野公园", "公园")]
        )
    ]


def test_detect_intent():
    assert detect_intent("我想去东京玩五天")[0] == IntentType.TRIP_PLAN
    assert detect_intent("东京这几天下雨吗")[0] == IntentType.WEATHER_QUERY
    assert detect_intent("你好呀")[0] == IntentType.CHITCHAT


@pytest.mark.asyncio
async def test_route_optimizer():
    optimizer = RouteOptimizer()
    result = await optimizer.optimize(
        [
            {"id": "a", "lat": 35.70, "lng": 139.70, "duration": 120},
            {"id": "b", "lat": 35.71, "lng": 139.71, "duration": 90},
            {"id": "c", "lat": 35.75, "lng": 139.75, "duration": 60},
        ]
    )
    assert len(result["optimized_order"]) == 3
    assert result["total_distance_km"] > 0


@pytest.mark.asyncio
async def test_build_structured_plan():
    plan = await build_structured_plan(
        {
            "destination": "东京",
            "start_date": None,
            "end_date": None,
            "travelers": 2,
            "budget": 20000,
            "travel_style": "relaxed",
        },
        _spots(),
        None,
    )
    assert plan["days"]
    assert plan["days"][0]["spots"]
    assert plan["title"].startswith("东京")


@pytest.mark.asyncio
async def test_mock_llm_extract_requirements():
    client = MockLLMClient()
    payload = client._extract_requirements(
        "用户输入: 我想去日本东京，4月份，5天，2人，预算2万，赏樱"
    )
    assert payload["destination"] == "东京"
    assert payload["budget"] == 20000
    assert payload["travelers"] == 2
