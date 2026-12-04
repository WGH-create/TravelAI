"""景点业务逻辑"""

import json
import logging
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any, Dict, List, Optional

from sqlalchemy import func, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import AsyncSessionLocal
from app.models.spot import Spot

logger = logging.getLogger(__name__)

STYLE_KEYWORDS = {
    "relaxed": ["休闲", "度假", "公园"],
    "adventurous": ["徒步", "探险", "自然"],
    "cultural": ["历史", "文化", "寺庙", "博物馆"],
    "family": ["亲子", "乐园", "公园"],
    "romantic": ["浪漫", "夜景", "海岛"],
    "foodie": ["美食", "小吃", "市场"],
    "photography": ["拍照", "风景", "夜景"],
    "business": ["市中心", "地标", "便捷"],
}


class SpotService:
    """景点服务"""

    def __init__(self, db: Optional[AsyncSession] = None):
        self.db = db

    @asynccontextmanager
    async def _session(self):
        if self.db is not None:
            yield self.db
        else:
            async with AsyncSessionLocal() as session:
                yield session

    async def search_spots(
        self,
        city: Optional[str] = None,
        category: Optional[str] = None,
        keyword: Optional[str] = None,
        limit: int = 20,
        offset: int = 0,
    ) -> List[Dict[str, Any]]:
        """按条件搜索景点"""
        async with self._session() as db:
            stmt = select(Spot)
            if city:
                stmt = stmt.where(Spot.city == city)
            if category:
                stmt = stmt.where(Spot.category == category)
            if keyword:
                like = f"%{keyword}%"
                stmt = stmt.where(
                    or_(Spot.name.ilike(like), Spot.description.ilike(like))
                )
            stmt = stmt.order_by(Spot.rating.desc(), Spot.review_count.desc())
            stmt = stmt.limit(limit).offset(offset)
            result = await db.execute(stmt)
            return [spot.to_dict() for spot in result.scalars().all()]

    async def count(self) -> int:
        async with self._session() as db:
            result = await db.execute(select(func.count()).select_from(Spot))
            return int(result.scalar() or 0)

    async def get_spot_by_id(self, spot_id: str) -> Optional[Dict[str, Any]]:
        """按 ID 获取景点"""
        async with self._session() as db:
            try:
                result = await db.execute(select(Spot).where(Spot.id == spot_id))
            except Exception:  # noqa: BLE001 - 非法 UUID
                return None
            spot = result.scalar_one_or_none()
            return spot.to_dict() if spot else None

    async def get_recommendations(
        self, city: str, style: str = "relaxed", limit: int = 10
    ) -> List[Dict[str, Any]]:
        """按城市 + 风格推荐景点"""
        spots = await self.search_spots(city=city, limit=limit * 2)
        tags = STYLE_KEYWORDS.get(style, [])

        def score(spot: Dict[str, Any]) -> float:
            spot_tags = " ".join(spot.get("tags") or [])
            boost = sum(1 for tag in tags if tag in spot_tags)
            return float(spot.get("rating") or 0) + boost * 0.3

        spots.sort(key=score, reverse=True)
        return spots[:limit]

    async def get_cities(self) -> List[Dict[str, Any]]:
        """获取有景点数据的城市列表"""
        async with self._session() as db:
            result = await db.execute(
                select(Spot.city, Spot.country, func.count(Spot.id))
                .group_by(Spot.city, Spot.country)
                .order_by(func.count(Spot.id).desc())
            )
            return [
                {"city": city, "country": country, "spot_count": count}
                for city, country, count in result.all()
            ]

    async def upsert_spots(self, spots: List[Dict[str, Any]]) -> int:
        """批量导入景点（按 name + city 去重）"""
        inserted = 0
        async with self._session() as db:
            for payload in spots:
                existing = await db.execute(
                    select(Spot).where(
                        Spot.name == payload["name"], Spot.city == payload["city"]
                    )
                )
                if existing.scalar_one_or_none():
                    continue

                db.add(
                    Spot(
                        name=payload["name"],
                        name_en=payload.get("name_en"),
                        city=payload["city"],
                        country=payload.get("country", "中国"),
                        category=payload.get("category", "地标"),
                        latitude=payload.get("latitude"),
                        longitude=payload.get("longitude"),
                        address=payload.get("address"),
                        description=payload.get("description"),
                        ticket_info=payload.get("ticket_info", {}),
                        rating=payload.get("rating", 0),
                        review_count=payload.get("review_count", 0),
                        recommend_duration=payload.get("recommend_duration", 120),
                        tags=payload.get("tags", []),
                        images=payload.get("images", []),
                        opening_hours=payload.get("opening_hours", {}),
                        best_season=payload.get("best_season", []),
                    )
                )
                inserted += 1
            await db.commit()

        logger.info(f"✅ 导入景点 {inserted} 条")
        return inserted

    async def seed_from_file(self, path: str) -> int:
        """从 JSON 文件导入景点"""
        file_path = Path(path)
        if not file_path.exists():
            logger.warning(f"⚠️ 种子数据不存在: {path}")
            return 0

        payload = json.loads(file_path.read_text(encoding="utf-8"))
        spots = payload.get("spots", payload) if isinstance(payload, dict) else payload
        return await self.upsert_spots(spots)
