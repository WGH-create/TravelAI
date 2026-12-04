"""景点数据模型"""
import uuid
from datetime import datetime

from sqlalchemy import (
    JSON,
    Column,
    DateTime,
    DECIMAL,
    Integer,
    String,
    Text,
)

from app.database import GUID, Base


class Spot(Base):
    """景点模型（景点库）"""

    __tablename__ = "spots"

    id = Column(GUID(), primary_key=True, default=uuid.uuid4)
    name = Column(String(200), nullable=False)
    name_en = Column(String(200))
    city = Column(String(100), nullable=False, index=True)
    country = Column(String(100), nullable=False, index=True)
    category = Column(String(50), nullable=False, index=True)

    latitude = Column(DECIMAL(10, 8))
    longitude = Column(DECIMAL(11, 8))
    address = Column(String(500))
    description = Column(Text)

    ticket_info = Column(JSON, default=dict)
    rating = Column(DECIMAL(3, 2), default=0)
    review_count = Column(Integer, default=0)
    recommend_duration = Column(Integer, default=120)
    tags = Column(JSON, default=list)
    images = Column(JSON, default=list)
    opening_hours = Column(JSON, default=dict)
    best_season = Column(JSON, default=list)

    # 预留：向量库中的文档编号，便于与 RAG 结果对齐
    embedding_id = Column(Integer, nullable=True)

    created_at = Column(DateTime, default=datetime.utcnow)
    updated_at = Column(DateTime, default=datetime.utcnow, onupdate=datetime.utcnow)

    def __repr__(self) -> str:
        return f"<Spot {self.name} ({self.city})>"

    def to_dict(self) -> dict:
        """序列化为字典（供 RAG 与 Agent 使用）"""
        return {
            "id": str(self.id),
            "name": self.name,
            "name_en": self.name_en,
            "city": self.city,
            "country": self.country,
            "category": self.category,
            "latitude": float(self.latitude) if self.latitude is not None else None,
            "longitude": float(self.longitude) if self.longitude is not None else None,
            "address": self.address,
            "description": self.description,
            "ticket_info": self.ticket_info or {},
            "rating": float(self.rating) if self.rating is not None else 0,
            "review_count": self.review_count or 0,
            "recommend_duration": self.recommend_duration or 120,
            "tags": self.tags or [],
            "images": self.images or [],
            "opening_hours": self.opening_hours or {},
            "best_season": self.best_season or [],
        }
