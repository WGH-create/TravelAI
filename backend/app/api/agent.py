"""Agent API 路由"""

import asyncio
import json
import logging
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query
from fastapi.responses import StreamingResponse
from sqlalchemy.ext.asyncio import AsyncSession

from app.agent.graph import run_travel_agent
from app.agent.memory import (
    clear_conversation_history,
    get_conversation_history,
    save_message,
)
from app.agent.streaming import paced_chunks
from app.database import get_db
from app.models.user import User
from app.schemas.agent import (
    AgentMessageRequest,
    AgentMessageResponse,
    ChatHistoryResponse,
    ChatMessage,
)
from app.utils.auth import get_current_user

router = APIRouter(prefix="/api/v1/agent", tags=["Agent"])
logger = logging.getLogger(__name__)


def _metadata(result: dict) -> dict:
    return {
        "intent": result.get("intent"),
        "destination": result.get("destination"),
        "mood": result.get("mood"),
        "interests": result.get("interests", []),
        "itinerary": result.get("draft_itinerary"),
        "weather_info": result.get("weather_info"),
        "rag": result.get("rag"),
        "suggested_actions": result.get("suggested_actions", []),
    }


def _response_payload(result: dict) -> dict:
    response = AgentMessageResponse(
        message=result.get("response", ""),
        intent=result.get("intent"),
        suggested_actions=result.get("suggested_actions", []),
        itinerary=result.get("draft_itinerary"),
        weather_info=result.get("weather_info"),
        rag=result.get("rag"),
    )
    return response.model_dump(mode="json")


def _sse(event: str, payload: dict) -> str:
    return (
        f"event: {event}\n"
        f"data: {json.dumps(payload, ensure_ascii=False)}\n\n"
    )


@router.post("/chat", response_model=AgentMessageResponse)
async def chat_with_agent(
    request: AgentMessageRequest,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """
    与旅行规划 Agent 对话

    用户输入旅行需求，Agent 返回完整的行程规划
    """
    try:
        history = await get_conversation_history(
            user_id=str(current_user.id), db=db, limit=8
        )
        await save_message(
            user_id=str(current_user.id),
            role="user",
            content=request.message,
            db=db,
        )

        context = dict(request.context or {})
        context.setdefault("conversation", history)
        result = await run_travel_agent(
            user_id=str(current_user.id),
            user_message=request.message,
            context=context,
        )

        await save_message(
            user_id=str(current_user.id),
            role="assistant",
            content=result.get("response", ""),
            db=db,
            metadata={
                "intent": result.get("intent"),
                "destination": result.get("destination"),
                "mood": result.get("mood"),
                "interests": result.get("interests", []),
                "itinerary": result.get("draft_itinerary"),
                "weather_info": result.get("weather_info"),
                "rag": result.get("rag"),
                "suggested_actions": result.get("suggested_actions", []),
            },
        )

        return AgentMessageResponse(
            message=result.get("response", ""),
            intent=result.get("intent"),
            suggested_actions=result.get("suggested_actions", []),
            itinerary=result.get("draft_itinerary"),
            weather_info=result.get("weather_info"),
            rag=result.get("rag"),
        )

    except Exception as exc:  # noqa: BLE001
        logger.exception("Agent 处理失败")
        raise HTTPException(status_code=500, detail=f"Agent 处理失败: {exc}")


@router.post("/chat/stream")
async def chat_with_agent_stream(
    request: AgentMessageRequest,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """SSE 流式对话：边生成边推送 delta，最后推送完整元数据。"""
    user_id = str(current_user.id)
    try:
        history = await get_conversation_history(user_id=user_id, db=db, limit=8)
        await save_message(
            user_id=user_id,
            role="user",
            content=request.message,
            db=db,
        )
        context = dict(request.context or {})
        context.setdefault("conversation", history)
    except Exception as exc:  # noqa: BLE001
        logger.exception("流式对话初始化失败")
        raise HTTPException(status_code=500, detail=f"Agent 处理失败: {exc}")

    async def event_generator():
        queue: asyncio.Queue = asyncio.Queue()
        loop = asyncio.get_running_loop()
        emitted_deltas = 0

        def push(kind: str, payload) -> None:
            loop.call_soon_threadsafe(queue.put_nowait, (kind, payload))

        async def worker() -> None:
            try:
                result = await run_travel_agent(
                    user_id=user_id,
                    user_message=request.message,
                    context=context,
                    on_token=lambda text: push("delta", text),
                    on_stage=lambda stage: push("status", {"stage": stage}),
                )
                await save_message(
                    user_id=user_id,
                    role="assistant",
                    content=result.get("response", ""),
                    metadata=_metadata(result),
                )
                await queue.put(("done", result))
            except Exception as exc:  # noqa: BLE001
                logger.exception("Agent 流式处理失败")
                await queue.put(("error", {"message": f"Agent 处理失败: {exc}"}))

        task = asyncio.create_task(worker())
        yield _sse("status", {"stage": "解析旅行需求"})
        try:
            while True:
                try:
                    kind, payload = await asyncio.wait_for(queue.get(), timeout=10)
                except asyncio.TimeoutError:
                    yield ": ping\n\n"
                    continue

                if kind == "status":
                    yield _sse("status", payload)
                elif kind == "delta":
                    if payload:
                        emitted_deltas += 1
                        yield _sse("delta", {"text": payload})
                elif kind == "done":
                    result = payload
                    response_text = result.get("response") or ""
                    if emitted_deltas == 0 and response_text:
                        async for chunk in paced_chunks(response_text, delay=0.025):
                            yield _sse("delta", {"text": chunk})
                    yield _sse("done", _response_payload(result))
                    break
                elif kind == "error":
                    yield _sse("error", payload)
                    break
        finally:
            if not task.done():
                task.cancel()

    return StreamingResponse(
        event_generator(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )


@router.get("/history", response_model=ChatHistoryResponse)
async def get_chat_history(
    limit: int = Query(default=20, ge=1, le=100),
    offset: int = Query(default=0, ge=0),
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """获取对话历史"""
    messages = await get_conversation_history(
        user_id=str(current_user.id), db=db, limit=limit, offset=offset
    )

    return ChatHistoryResponse(
        messages=[ChatMessage.model_validate(message) for message in messages],
        total=len(messages),
        has_more=len(messages) == limit,
    )


@router.delete("/history")
async def clear_chat_history(
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """清除对话历史"""
    count = await clear_conversation_history(user_id=str(current_user.id), db=db)
    return {"message": f"已清除 {count} 条对话记录"}
