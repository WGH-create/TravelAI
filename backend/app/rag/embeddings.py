"""嵌入模型"""

import hashlib
import re
from typing import List

from app.config import get_settings

settings = get_settings()


class HashingEmbeddings:
    """
    本地离线嵌入（Hashing Trick）。

    无需 API Key 与网络，用于没有配置嵌入服务时的 RAG 演示。
    对中文按字 + 二字组合、对英文按单词做哈希投影，再做 L2 归一化。
    与 langchain 的 Embeddings 接口（embed_documents / embed_query）保持兼容。
    """

    def __init__(self, dimension: int = 384):
        self.dimension = dimension

    def _tokens(self, text: str) -> List[str]:
        text = (text or "").lower()
        tokens: List[str] = []

        # 英文 / 数字单词
        tokens.extend(re.findall(r"[a-z0-9]+", text))

        # 中文单字与二字组合
        chinese = re.findall(r"[\u4e00-\u9fa5]", text)
        tokens.extend(chinese)
        tokens.extend(
            "".join(chinese[i : i + 2]) for i in range(len(chinese) - 1)
        )
        return tokens

    def _embed(self, text: str) -> List[float]:
        vector = [0.0] * self.dimension
        for token in self._tokens(text):
            digest = hashlib.md5(token.encode("utf-8")).digest()
            index = int.from_bytes(digest[:4], "little") % self.dimension
            sign = 1.0 if digest[4] % 2 == 0 else -1.0
            vector[index] += sign

        # L2 归一化
        norm = sum(value * value for value in vector) ** 0.5
        if norm:
            vector = [value / norm for value in vector]
        return vector

    def embed_documents(self, texts: List[str]) -> List[List[float]]:
        return [self._embed(text) for text in texts]

    def embed_query(self, text: str) -> List[float]:
        return self._embed(text)


def _openai_embeddings(model: str, api_key: str, base_url: str | None):
    from langchain_openai import OpenAIEmbeddings

    kwargs = {
        "model": model,
        "api_key": api_key,
        "check_embedding_ctx_length": False,
    }
    if base_url:
        kwargs["base_url"] = base_url
    return OpenAIEmbeddings(**kwargs)


def get_embeddings():
    """获取嵌入模型。

    优先级：显式配置的在线模型（qwen / openai）→ 本地哈希嵌入。
    在线模型不可用时自动回落到 HashingEmbeddings，保证 RAG 不中断。
    """
    provider = (settings.EMBEDDING_PROVIDER or "auto").lower()

    if provider in ("qwen", "auto") and settings.QWEN_API_KEY:
        try:
            return _openai_embeddings(
                settings.EMBEDDING_MODEL,
                settings.QWEN_API_KEY,
                settings.QWEN_BASE_URL,
            )
        except Exception:
            pass

    if provider in ("openai", "auto") and settings.OPENAI_API_KEY:
        try:
            return _openai_embeddings(
                settings.EMBEDDING_MODEL,
                settings.OPENAI_API_KEY,
                settings.OPENAI_BASE_URL,
            )
        except Exception:
            pass

    return HashingEmbeddings(dimension=settings.EMBEDDING_DIMENSION)
