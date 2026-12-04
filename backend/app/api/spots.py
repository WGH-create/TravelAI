"""景点 API"""

import logging
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query

from app.schemas.trip import ItinerarySpotOut  # noqa: F401  保持 schema 导出完整
from app.services.spot_service import SpotService

router = APIRouter(prefix="/api/v1/spots", tags=["景点"])
logger = logging.getLogger(__name__)


@router.get("")
async def list_spots(
    city: Optional[str] = Query(default=None, description="城市"),
    category: Optional[str] = Query(default=None, description="类别"),
    keyword: Optional[str] = Query(default=None, description="关键词"),
    limit: int = Query(default=20, ge=1, le=100),
    offset: int = Query(default=0, ge=0),
):
    """景点列表 / 搜索"""
    service = SpotService()
    return await service.search_spots(
        city=city,
        category=category,
        keyword=keyword,
        limit=limit,
        offset=offset,
    )


@router.get("/cities")
async def list_cities():
    """有景点数据的城市"""
    service = SpotService()
    return await service.get_cities()


@router.get("/recommend")
async def recommend_spots(
    city: str = Query(..., description="城市"),
    style: str = Query(default="relaxed", description="旅行风格"),
    limit: int = Query(default=10, ge=1, le=50),
):
    """按城市与旅行风格推荐景点"""
    service = SpotService()
    return await service.get_recommendations(city=city, style=style, limit=limit)


@router.get("/{spot_id}")
async def get_spot(spot_id: str):
    """景点详情"""
    service = SpotService()
    spot = await service.get_spot_by_id(spot_id)
    if not spot:
        raise HTTPException(status_code=404, detail="景点不存在")
    return spot
