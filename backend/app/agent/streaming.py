"""Agent 流式输出上下文

节点通过 ContextVar 拿到当前请求的 token / stage 回调，
这样 LangGraph 节点内部可以边生成边推送，而不用把回调塞进状态。
"""

from contextvars import ContextVar
from typing import AsyncIterator, Callable, List, Optional

TokenCallback = Callable[[str], None]
StageCallback = Callable[[str], None]

_token_callback: ContextVar[Optional[TokenCallback]] = ContextVar(
    "travelai_token_callback", default=None
)
_stage_callback: ContextVar[Optional[StageCallback]] = ContextVar(
    "travelai_stage_callback", default=None
)


def set_stream_callbacks(
    on_token: Optional[TokenCallback] = None,
    on_stage: Optional[StageCallback] = None,
) -> tuple:
    """绑定当前请求的流式回调，返回用于恢复的 token。"""
    return _token_callback.set(on_token), _stage_callback.set(on_stage)


def reset_stream_callbacks(tokens: tuple) -> None:
    _token_callback.reset(tokens[0])
    _stage_callback.reset(tokens[1])


def has_token_listener() -> bool:
    return _token_callback.get() is not None


def emit_token(text: str) -> None:
    callback = _token_callback.get()
    if callback and text:
        callback(text)


def emit_stage(stage: str) -> None:
    callback = _stage_callback.get()
    if callback and stage:
        callback(stage)


def split_text(text: str, max_chars: int = 72) -> List[str]:
    """按行切分文本，单行过长时再按字符切，保留换行符。"""
    if not text:
        return []
    chunks: List[str] = []
    for line in text.splitlines(keepends=True):
        while len(line) > max_chars:
            chunks.append(line[:max_chars])
            line = line[max_chars:]
        if line:
            chunks.append(line)
    if not chunks:
        chunks = [text]
    return chunks


async def paced_chunks(
    text: str, delay: float = 0.02, max_chars: int = 72
) -> AsyncIterator[str]:
    """没有真实 token 流时，按行/字符匀速输出，保持打字机体验。"""
    import asyncio

    for chunk in split_text(text, max_chars=max_chars):
        yield chunk
        if delay > 0:
            await asyncio.sleep(delay)
