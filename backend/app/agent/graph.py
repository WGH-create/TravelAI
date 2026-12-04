"""LangGraph Agent 图构建"""

import logging
from typing import Any, Dict, Optional

from langgraph.graph import END, StateGraph

from app.agent.nodes import (
    fetch_weather,
    generate_itinerary,
    generate_response,
    is_trip_planning_complete,
    optimize_route,
    parse_requirements,
    recommend_destinations,
    route_after_parse,
    search_spots,
    should_retry,
)
from app.agent.state import AgentState
from app.agent.streaming import reset_stream_callbacks, set_stream_callbacks

logger = logging.getLogger(__name__)


def create_travel_agent_graph():
    """
    创建旅行规划 Agent 图

    工作流：
    解析需求 → 搜索景点 → 获取天气 → 生成行程 → 优化路线 → 生成回复
    """
    graph = StateGraph(AgentState)

    graph.add_node("parse_requirements", parse_requirements)
    graph.add_node("recommend_destinations", recommend_destinations)
    graph.add_node("search_spots", search_spots)
    graph.add_node("fetch_weather", fetch_weather)
    graph.add_node("generate_itinerary", generate_itinerary)
    graph.add_node("optimize_route", optimize_route)
    graph.add_node("generate_response", generate_response)

    graph.set_entry_point("parse_requirements")

    graph.add_conditional_edges(
        "parse_requirements",
        route_after_parse,
        {
            "recommend_destinations": "recommend_destinations",
            "generate_response": "generate_response",
            "search_spots": "search_spots",
        },
    )
    graph.add_edge("recommend_destinations", "generate_response")
    graph.add_edge("search_spots", "fetch_weather")
    graph.add_edge("fetch_weather", "generate_itinerary")
    graph.add_edge("generate_itinerary", "optimize_route")
    graph.add_edge("optimize_route", "generate_response")
    graph.add_edge("generate_response", END)

    compiled_graph = graph.compile()

    logger.info("✅ TravelAI Agent 图构建完成")
    return compiled_graph


# 全局 Agent 实例（编译后的图是线程安全的，可复用）
_travel_agent: Optional[Any] = None


def get_travel_agent():
    """获取 Agent 实例（单例）"""
    global _travel_agent

    if _travel_agent is None:
        _travel_agent = create_travel_agent_graph()

    return _travel_agent


def build_initial_state(
    user_id: str, user_message: str, context: Optional[dict] = None
) -> AgentState:
    """构造初始状态"""
    initial_state: AgentState = {
        "user_id": user_id,
        "user_message": user_message,
        "intent": None,
        "intent_confidence": 0.0,
        "destination": None,
        "start_date": None,
        "end_date": None,
        "budget": None,
        "travelers": None,
        "travel_style": None,
        "mood": None,
        "interests": [],
        "recommendation_mode": False,
        "conversation": [],
        "retrieved_spots": [],
        "retrieved_guides": [],
        "rag_trace": None,
        "weather_info": None,
        "draft_itinerary": None,
        "optimized_itinerary": None,
        "flight_options": [],
        "hotel_options": [],
        "messages": [],
        "response": None,
        "suggested_actions": [],
        "error": None,
        "retry_count": 0,
    }

    if context:
        for key, value in context.items():
            if key in initial_state:
                initial_state[key] = value

    return initial_state


async def run_travel_agent(
    user_id: str,
    user_message: str,
    context: dict = None,
    on_token=None,
    on_stage=None,
) -> dict:
    """
    运行旅行规划 Agent

    Args:
        user_id: 用户 ID
        user_message: 用户消息
        context: 上下文信息（可选）
        on_token: 流式 token 回调（可选）
        on_stage: 阶段变化回调（可选）

    Returns:
        Agent 执行结果
    """
    logger.info(f"🚀 [Agent] 开始处理用户请求: {user_message[:50]}...")

    initial_state = build_initial_state(user_id, user_message, context)
    callbacks = set_stream_callbacks(on_token, on_stage)

    agent = get_travel_agent()
    try:
        result = await agent.ainvoke(initial_state)
    finally:
        reset_stream_callbacks(callbacks)

    logger.info("✅ [Agent] 处理完成")

    draft = result.get("draft_itinerary") or {}

    return {
        "response": result.get("response"),
        "intent": getattr(result.get("intent"), "value", result.get("intent")),
        "intent_confidence": result.get("intent_confidence", 0.0),
        "suggested_actions": result.get("suggested_actions", []),
        "weather_info": result.get("weather_info"),
        "draft_itinerary": draft,
        "plan": draft.get("plan") if isinstance(draft, dict) else None,
        "optimized_itinerary": result.get("optimized_itinerary"),
        "destination": result.get("destination"),
        "start_date": result.get("start_date"),
        "end_date": result.get("end_date"),
        "budget": result.get("budget"),
        "travelers": result.get("travelers"),
        "mood": result.get("mood"),
        "interests": result.get("interests", []),
        "recommendation_mode": result.get("recommendation_mode", False),
        "travel_style": getattr(
            result.get("travel_style"), "value", result.get("travel_style")
        ),
        "retrieved_spots": result.get("retrieved_spots", []),
        "rag": result.get("rag_trace"),
    }
