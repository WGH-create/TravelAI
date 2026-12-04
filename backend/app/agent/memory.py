"""对话记忆管理

优先使用 Redis 持久化；Redis 不可用时自动降级为进程内记忆，
保证本地开发无需额外服务也能跑通。
"""

import json
import logging
import uuid
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional

from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings

logger = logging.getLogger(__name__)
settings = get_settings()

KEY_PREFIX = "travelai:chat"
MAX_MESSAGES = 200

# 进程内兜底存储
_local_store: Dict[str, List[Dict[str, Any]]] = {}
_redis_client: Optional[Any] = None
_redis_checked = False


async def _get_redis():
    """惰性获取 Redis 客户端；连接失败返回 None"""
    global _redis_client, _redis_checked

    if _redis_checked:
        return _redis_client

    _redis_checked = True
    try:
        import redis.asyncio as aioredis

        client = aioredis.from_url(
            settings.REDIS_URL,
            encoding="utf-8",
            decode_responses=True,
            socket_connect_timeout=1,
            socket_timeout=2,
        )
        await client.ping()
        _redis_client = client
        logger.info("🧠 对话记忆使用 Redis")
    except Exception as exc:  # noqa: BLE001
        logger.info(f"ℹ️ Redis 不可用（{exc}），对话记忆使用进程内存储")
        _redis_client = None

    return _redis_client


def _key(user_id: str) -> str:
    return f"{KEY_PREFIX}:{user_id}"


async def save_message(
    user_id: str,
    role: str,
    content: str,
    db: Optional[AsyncSession] = None,
    metadata: Optional[Dict[str, Any]] = None,
) -> Dict[str, Any]:
    """保存一条对话消息"""
    message = {
        "id": uuid.uuid4().hex,
        "role": role,
        "content": content or "",
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "metadata": metadata or {},
    }

    client = await _get_redis()
    if client is not None:
        try:
            await client.rpush(_key(user_id), json.dumps(message, ensure_ascii=False))
            await client.ltrim(_key(user_id), -MAX_MESSAGES, -1)
            return message
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ Redis 写入失败: {exc}")

    _local_store.setdefault(user_id, []).append(message)
    _local_store[user_id] = _local_store[user_id][-MAX_MESSAGES:]
    return message


async def get_conversation_history(
    user_id: str,
    db: Optional[AsyncSession] = None,
    limit: int = 20,
    offset: int = 0,
) -> List[Dict[str, Any]]:
    """获取对话历史（按时间正序返回）"""
    raw_items: List[str] = []

    client = await _get_redis()
    if client is not None:
        try:
            raw_items = await client.lrange(_key(user_id), 0, -1)
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ Redis 读取失败: {exc}")
            raw_items = []

    if raw_items:
        messages = [json.loads(item) for item in raw_items]
    else:
        messages = list(_local_store.get(user_id, []))

    # limit / offset 从最新往前取，再转成正序
    if offset:
        messages = messages[: max(len(messages) - offset, 0)]
    selected = messages[-limit:] if limit else messages

    return selected


async def clear_conversation_history(
    user_id: str, db: Optional[AsyncSession] = None
) -> int:
    """清除对话历史，返回清除条数"""
    count = len(await get_conversation_history(user_id, db, limit=MAX_MESSAGES))

    client = await _get_redis()
    if client is not None:
        try:
            await client.delete(_key(user_id))
            return count
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ Redis 删除失败: {exc}")

    _local_store.pop(user_id, None)
    return count


class MemoryManager:
    """记忆管理门面（便于在 Agent 中复用）"""

    async def load(self, user_id: str, limit: int = 10) -> List[Dict[str, Any]]:
        return await get_conversation_history(user_id, limit=limit)

    async def append(self, user_id: str, role: str, content: str) -> Dict[str, Any]:
        return await save_message(user_id, role, content)

    async def clear(self, user_id: str) -> int:
        return await clear_conversation_history(user_id)
