"""预订数据模型"""
import uuid
from datetime import datetime

from sqlalchemy import JSON, Column, DateTime, ForeignKey, Integer, String
from sqlalchemy.orm import relationship

from app.database import GUID, Base


class Booking(Base):
    """预订记录（机票 / 酒店 / 门票）"""

    __tablename__ = "bookings"

    id = Column(GUID(), primary_key=True, default=uuid.uuid4)
    trip_id = Column(GUID(), ForeignKey("trips.id"), nullable=False, index=True)

    booking_type = Column(String(20), nullable=False)  # flight / hotel / ticket
    provider = Column(String(100))  # 航司 / 酒店 / 平台
    title = Column(String(200))  # 航班号或酒店名
    price = Column(Integer, default=0)
    currency = Column(String(10), default="CNY")
    status = Column(String(20), default="pending")  # pending / confirmed / cancelled
    details = Column(JSON, default=dict)

    created_at = Column(DateTime, default=datetime.utcnow)
    updated_at = Column(DateTime, default=datetime.utcnow, onupdate=datetime.utcnow)

    trip = relationship("Trip", back_populates="bookings")

    def __repr__(self) -> str:
        return f"<Booking {self.booking_type} {self.title}>"
