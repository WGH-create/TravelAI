"""行程相关 Pydantic 模型"""

from datetime import date, datetime
from typing import Any, Dict, List, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


class ItinerarySpotOut(BaseModel):
    """行程中的景点"""

    model_config = ConfigDict(from_attributes=True)

    id: UUID
    spot_id: UUID
    order_index: int
    start_time: Optional[str] = None
    end_time: Optional[str] = None
    duration_minutes: int = 120
    transport_to_next: Optional[str] = None
    estimated_cost: int = 0
    notes: Optional[str] = None

    # 由关联的 Spot 展平而来，方便前端直接渲染
    name: Optional[str] = None
    category: Optional[str] = None
    address: Optional[str] = None
    latitude: Optional[float] = None
    longitude: Optional[float] = None
    rating: Optional[float] = None


class ItineraryDayOut(BaseModel):
    """每日行程"""

    model_config = ConfigDict(from_attributes=True)

    id: UUID
    day_number: int
    date: date
    theme: Optional[str] = None
    summary: Optional[str] = None
    weather_info: Optional[Dict[str, Any]] = None
    spots: List[ItinerarySpotOut] = Field(default_factory=list)


class TripBase(BaseModel):
    """行程基础字段"""

    title: str = Field(..., min_length=1, max_length=200)
    destination: str = Field(..., min_length=1, max_length=200)
    start_date: date
    end_date: date
    budget: int = Field(default=0, ge=0)
    travelers: int = Field(default=1, ge=1, le=50)
    requirements: Dict[str, Any] = Field(default_factory=dict)


class TripCreate(TripBase):
    """创建行程"""


class TripUpdate(BaseModel):
    """更新行程"""

    title: Optional[str] = Field(default=None, max_length=200)
    destination: Optional[str] = Field(default=None, max_length=200)
    start_date: Optional[date] = None
    end_date: Optional[date] = None
    budget: Optional[int] = Field(default=None, ge=0)
    travelers: Optional[int] = Field(default=None, ge=1, le=50)
    status: Optional[str] = None
    requirements: Optional[Dict[str, Any]] = None


class TripOut(BaseModel):
    """行程详情"""

    model_config = ConfigDict(from_attributes=True)

    id: UUID
    title: str
    destination: str
    start_date: date
    end_date: date
    budget: int
    travelers: int
    status: str
    requirements: Dict[str, Any] = Field(default_factory=dict)
    generated_plan: Optional[Dict[str, Any]] = None
    created_at: datetime
    updated_at: datetime
    days: List[ItineraryDayOut] = Field(default_factory=list)


class TripListOut(BaseModel):
    """行程列表"""

    items: List[TripOut]
    total: int


class TripGenerateRequest(BaseModel):
    """重新生成行程的请求"""

    extra_requirements: Optional[str] = Field(
        default=None, description="补充要求，例如“想多安排一些美食”"
    )


class TripGenerateResponse(BaseModel):
    """生成行程的响应"""

    trip: TripOut
    message: str
    suggested_actions: List[str] = Field(default_factory=list)


class TripImportRequest(BaseModel):
    """把 Agent 对话中生成的计划导入为正式行程"""

    plan: Dict[str, Any]
