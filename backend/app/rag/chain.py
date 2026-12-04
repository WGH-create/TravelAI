"""RAG 知识库 Chain"""

import logging
from typing import Any, Dict, List, Optional

from langchain_core.documents import Document

from app.config import get_settings
from app.rag.embeddings import get_embeddings
from app.rag.vectorstore import get_vectorstore

logger = logging.getLogger(__name__)
settings = get_settings()

CITY_ALIASES = {
    "日本东京": "东京",
    "东京": "东京",
    "tokyo": "东京",
    "京都": "京都",
    "大阪": "大阪",
    "三亚": "三亚",
    "丽江": "丽江",
    "大理": "大理",
    "曼谷": "曼谷",
    "北京": "北京",
    "上海": "上海",
    "成都": "成都",
    "西安": "西安",
    "杭州": "杭州",
    "重庆": "重庆",
    "厦门": "厦门",
    "青岛": "青岛",
    "桂林": "桂林",
    "昆明": "昆明",
}

KNOWN_CATEGORIES = {
    "寺庙",
    "博物馆",
    "公园",
    "自然风光",
    "地标",
    "购物",
    "美食",
    "主题乐园",
    "历史遗迹",
    "街区",
    "海岛",
}


def normalize_city(city: Optional[str]) -> Optional[str]:
    """城市名归一化"""
    if not city:
        return None
    cleaned = city.strip()
    if cleaned in CITY_ALIASES:
        return CITY_ALIASES[cleaned]
    lowered = cleaned.lower()
    return CITY_ALIASES.get(lowered, cleaned)


def _parse_tags(value: Any) -> List[str]:
    if isinstance(value, list):
        return value
    if isinstance(value, str) and value:
        return [tag.strip() for tag in value.split(",") if tag.strip()]
    return []


class RAGChain:
    """RAG 知识库 Chain"""

    def __init__(self):
        self.embeddings = get_embeddings()
        self.vectorstore = get_vectorstore("travel_spots", self.embeddings)
        self._guide_store = None

    @property
    def guide_store(self):
        if self._guide_store is None:
            self._guide_store = get_vectorstore("travel_guides", self.embeddings)
        return self._guide_store

    async def search_spots(
        self,
        query: str,
        top_k: int = 10,
        filters: Optional[Dict[str, Any]] = None,
    ) -> List[Dict[str, Any]]:
        """搜索景点"""
        logger.info(f"🔍 RAG 搜索: {query}")

        clean_filters: Dict[str, Any] = {}
        if filters:
            city = normalize_city(filters.get("city"))
            if city:
                clean_filters["city"] = city
            category = filters.get("category")
            if category in KNOWN_CATEGORIES:
                clean_filters["category"] = category

        try:
            results = self.vectorstore.similarity_search_with_score(
                query=query,
                k=top_k,
                filter=clean_filters or None,
            )
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ 向量检索失败: {exc}")
            return []

        spots: List[Dict[str, Any]] = []
        for doc, score in results:
            metadata = doc.metadata or {}
            spot = {
                "id": metadata.get("id"),
                "name": metadata.get("name"),
                "name_en": metadata.get("name_en"),
                "city": metadata.get("city"),
                "country": metadata.get("country"),
                "category": metadata.get("category"),
                "address": metadata.get("address"),
                "latitude": metadata.get("latitude"),
                "longitude": metadata.get("longitude"),
                "rating": metadata.get("rating", 0),
                "ticket_info": metadata.get("ticket_info") or {},
                "description": (doc.page_content or "")[:500],
                "recommend_duration": metadata.get("recommend_duration", 120),
                "tags": _parse_tags(metadata.get("tags")),
                "source": "amap"
                if "高德POI" in _parse_tags(metadata.get("tags"))
                else "knowledge_base",
                "relevance_score": round(max(0.0, 1 - float(score)), 4),
            }
            spots.append(spot)

        # 相关性相同时按评分排序
        spots.sort(
            key=lambda item: (item["relevance_score"], float(item.get("rating") or 0)),
            reverse=True,
        )

        logger.info(f"✅ 找到 {len(spots)} 个相关景点")
        return spots

    async def search_guides(
        self,
        query: str,
        top_k: int = 5,
        city: Optional[str] = None,
    ) -> List[Dict[str, Any]]:
        """搜索旅行攻略"""
        clean_city = normalize_city(city)
        filter_dict = {"city": clean_city} if clean_city else None
        try:
            results = self.guide_store.similarity_search(
                query=query, k=top_k, filter=filter_dict
            )
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ 攻略检索失败: {exc}")
            return []

        return [
            {
                "id": doc.metadata.get("id"),
                "title": doc.metadata.get("title"),
                "source": doc.metadata.get("source"),
                "content": doc.page_content,
                "url": doc.metadata.get("url"),
            }
            for doc in results
        ]

    async def add_spots(self, spots: List[Dict[str, Any]]) -> int:
        """添加景点到知识库"""
        docs: List[Document] = []

        for spot in spots:
            tags = spot.get("tags", [])
            docs.append(
                Document(
                    page_content=spot.get("description", "") or spot.get("name", ""),
                    metadata={
                        "id": str(spot.get("id")),
                        "name": spot.get("name") or "",
                        "name_en": spot.get("name_en") or "",
                        "city": spot.get("city") or "",
                        "country": spot.get("country") or "",
                        "category": spot.get("category") or "",
                        "address": spot.get("address") or "",
                        "latitude": float(spot.get("latitude") or 0),
                        "longitude": float(spot.get("longitude") or 0),
                        "rating": float(spot.get("rating") or 0),
                        "ticket_info": str(spot.get("ticket_info") or {}),
                        "recommend_duration": int(spot.get("recommend_duration") or 120),
                        # Chroma 只接受标量元数据，列表转成逗号分隔字符串
                        "tags": ",".join(tags) if isinstance(tags, list) else str(tags),
                        "type": "spot",
                    },
                )
            )

        if not docs:
            return 0

        # 部分兼容接口限制单次 embedding 批量（如 10 条），分片写入更稳
        for index in range(0, len(docs), 8):
            self.vectorstore.add_documents(docs[index : index + 8])
        logger.info(f"✅ 添加 {len(docs)} 个景点到知识库")
        return len(docs)

    async def add_guides(self, guides: List[Dict[str, Any]]) -> int:
        """添加旅行攻略到知识库"""
        docs: List[Document] = []
        for guide in guides:
            docs.append(
                Document(
                    page_content=guide.get("content", ""),
                    metadata={
                        "id": str(guide.get("id") or guide.get("title") or ""),
                        "title": guide.get("title") or "",
                        "city": normalize_city(guide.get("city")) or "",
                        "source": guide.get("source") or "TravelAI 攻略库",
                        "url": guide.get("url") or "",
                        "type": "guide",
                    },
                )
            )

        if not docs:
            return 0

        for index in range(0, len(docs), 8):
            self.guide_store.add_documents(docs[index : index + 8])
        logger.info(f"✅ 添加 {len(docs)} 条攻略到知识库")
        return len(docs)

    async def generate_context(
        self, destination: str, travel_style: str, duration: int
    ) -> str:
        """生成旅行上下文"""
        spots = await self.search_spots(
            query=f"{destination} {travel_style} 热门",
            top_k=10,
            filters={"city": destination},
        )
        guides = await self.search_guides(query=f"{destination} 攻略 tips", top_k=3)

        context = f"**{destination} 旅行信息汇总（{duration} 天）**\n\n"

        if spots:
            context += "### 🏛️ 热门景点\n"
            for spot in spots[:5]:
                context += f"- {spot['name']}（评分 {spot.get('rating', 0)}）\n"
            context += "\n"

        if guides:
            context += "### 📖 旅行攻略\n"
            for guide in guides[:3]:
                context += f"- {guide['title']}\n"

        return context
