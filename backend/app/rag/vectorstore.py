"""向量存储

优先使用 Chroma；未安装或未配置时自动降级为内置轻量向量库，
保证离线环境也能完整跑通 RAG 链路。
"""

import json
import logging
import math
import os
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from app.config import get_settings
from app.rag.embeddings import get_embeddings

logger = logging.getLogger(__name__)
settings = get_settings()


def _doc_content(doc: Any) -> str:
    return getattr(doc, "page_content", str(doc))


def _doc_metadata(doc: Any) -> Dict[str, Any]:
    return getattr(doc, "metadata", {}) or {}


class SimpleVectorStore:
    """轻量向量库：余弦相似度 + JSON 持久化"""

    def __init__(
        self,
        collection_name: str = "travel_spots",
        embedding_function: Optional[Any] = None,
        persist_directory: Optional[str] = None,
    ):
        self.collection_name = collection_name
        self.embedding_function = embedding_function or get_embeddings()
        self.persist_directory = Path(
            persist_directory or settings.VECTOR_STORE_PATH
        )
        self.persist_directory.mkdir(parents=True, exist_ok=True)
        self.file_path = self.persist_directory / f"{collection_name}.json"
        self._items: List[Dict[str, Any]] = []
        self._load()

    def _load(self) -> None:
        if not self.file_path.exists():
            return
        try:
            self._items = json.loads(self.file_path.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError) as exc:
            logger.warning(f"⚠️ 向量库文件损坏，已重置: {exc}")
            self._items = []

    def _save(self) -> None:
        self.file_path.write_text(
            json.dumps(self._items, ensure_ascii=False), encoding="utf-8"
        )

    def add_documents(self, documents: List[Any]) -> List[str]:
        if not documents:
            return []

        texts = [_doc_content(doc) for doc in documents]
        vectors = self.embedding_function.embed_documents(texts)

        ids: List[str] = []
        for doc, vector in zip(documents, vectors):
            metadata = _doc_metadata(doc)
            item_id = str(metadata.get("id") or f"{self.collection_name}-{len(self._items)}")
            payload = {
                "id": item_id,
                "content": _doc_content(doc),
                "metadata": metadata,
                "embedding": vector,
            }
            # 同一 id 覆盖旧数据
            self._items = [item for item in self._items if item["id"] != item_id]
            self._items.append(payload)
            ids.append(item_id)

        self._save()
        return ids

    def _filter_match(self, metadata: Dict[str, Any], filters: Optional[Dict]) -> bool:
        if not filters:
            return True
        for key, value in filters.items():
            if value is None or value == "":
                continue
            if isinstance(value, (list, tuple, set)):
                if metadata.get(key) not in value:
                    return False
            elif self._values_equal(metadata.get(key), value):
                continue
            else:
                return False
        return True

    @staticmethod
    def _values_equal(left: Any, right: Any) -> bool:
        if left is None:
            return False
        if isinstance(right, (int, float)) and isinstance(left, (int, float)):
            return float(left) == float(right)
        return str(left) == str(right)

    @staticmethod
    def _cosine(left: List[float], right: List[float]) -> float:
        if not left or not right:
            return 0.0
        dot = sum(a * b for a, b in zip(left, right))
        norm_left = math.sqrt(sum(a * a for a in left))
        norm_right = math.sqrt(sum(b * b for b in right))
        if not norm_left or not norm_right:
            return 0.0
        return dot / (norm_left * norm_right)

    def similarity_search_with_score(
        self,
        query: str,
        k: int = 4,
        filter: Optional[Dict[str, Any]] = None,
    ) -> List[Tuple[Any, float]]:
        from langchain_core.documents import Document

        query_vector = self.embedding_function.embed_query(query)

        scored = []
        for item in self._items:
            if not self._filter_match(item.get("metadata", {}), filter):
                continue
            similarity = self._cosine(query_vector, item.get("embedding", []))
            scored.append(
                (
                    Document(
                        page_content=item.get("content", ""),
                        metadata=item.get("metadata", {}),
                    ),
                    1.0 - similarity,  # 距离越小越相关，与 Chroma 口径一致
                )
            )

        scored.sort(key=lambda pair: pair[1])
        return scored[:k]

    def similarity_search(
        self,
        query: str,
        k: int = 4,
        filter: Optional[Dict[str, Any]] = None,
    ) -> List[Any]:
        return [
            doc
            for doc, _score in self.similarity_search_with_score(query, k, filter)
        ]

    def count(self) -> int:
        return len(self._items)

    def delete_collection(self) -> None:
        self._items = []
        if self.file_path.exists():
            self.file_path.unlink()


def _create_chroma(collection_name: str, embedding_function: Any):
    from langchain_chroma import Chroma

    return Chroma(
        collection_name=collection_name,
        embedding_function=embedding_function,
        persist_directory=settings.VECTOR_STORE_PATH,
    )


_store_cache: Dict[str, Any] = {}


def get_vectorstore(
    collection_name: str = "travel_spots",
    embedding_function: Optional[Any] = None,
):
    """获取向量存储（带缓存的单例，按 collection 区分）"""
    cache_key = f"{settings.VECTOR_STORE_TYPE}:{collection_name}"
    if cache_key in _store_cache:
        return _store_cache[cache_key]

    embeddings = embedding_function or get_embeddings()
    store: Any

    if settings.VECTOR_STORE_TYPE == "chroma":
        try:
            store = _create_chroma(collection_name, embeddings)
            logger.info(f"📦 使用 Chroma 向量库: {collection_name}")
        except Exception as exc:  # noqa: BLE001
            logger.warning(
                f"⚠️ Chroma 不可用（{exc}），降级为内置向量库: {collection_name}"
            )
            store = SimpleVectorStore(collection_name, embeddings)
    else:
        store = SimpleVectorStore(collection_name, embeddings)

    _store_cache[cache_key] = store
    return store
