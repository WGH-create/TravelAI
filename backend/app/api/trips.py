"""行程 API"""

import logging
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.models.user import User
from app.schemas.trip import (
    ItineraryDayOut,
    TripCreate,
    TripGenerateRequest,
    TripGenerateResponse,
    TripImportRequest,
    TripListOut,
    TripOut,
    TripUpdate,
)
from app.services.trip_service import TripService, trip_to_dict
from app.utils.auth import get_current_user

router = APIRouter(prefix="/api/v1/trips", tags=["行程"])
logger = logging.getLogger(__name__)


def _to_out(trip) -> TripOut:
    return TripOut.model_validate(trip_to_dict(trip))


@router.get("", response_model=TripListOut)
async def list_trips(
    status: Optional[str] = Query(default=None, description="按状态筛选"),
    limit: int = Query(default=20, ge=1, le=100),
    offset: int = Query(default=0, ge=0),
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """获取我的行程列表"""
    service = TripService(db)
    trips, total = await service.list(
        str(current_user.id), status=status, limit=limit, offset=offset
    )
    return TripListOut(items=[_to_out(trip) for trip in trips], total=total)


@router.post("", response_model=TripOut, status_code=201)
async def create_trip(
    payload: TripCreate,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """创建行程"""
    service = TripService(db)
    trip = await service.create(str(current_user.id), payload)
    return _to_out(trip)


@router.post("/import", response_model=TripOut, status_code=201)
async def import_plan(
    payload: TripImportRequest,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """把 Agent 对话中生成的计划导入为正式行程"""
    service = TripService(db)
    trip = await service.import_plan(str(current_user.id), payload.plan)
    if not trip:
        raise HTTPException(status_code=400, detail="计划内容为空，无法导入")
    return _to_out(trip)


@router.get("/{trip_id}", response_model=TripOut)
async def get_trip(
    trip_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """获取行程详情"""
    service = TripService(db)
    trip = await service.get(str(current_user.id), trip_id)
    if not trip:
        raise HTTPException(status_code=404, detail="行程不存在")
    return _to_out(trip)


@router.patch("/{trip_id}", response_model=TripOut)
async def update_trip(
    trip_id: str,
    payload: TripUpdate,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """更新行程"""
    service = TripService(db)
    trip = await service.update(str(current_user.id), trip_id, payload)
    if not trip:
        raise HTTPException(status_code=404, detail="行程不存在")
    trip = await service.get(str(current_user.id), trip_id)
    return _to_out(trip)


@router.delete("/{trip_id}")
async def delete_trip(
    trip_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """删除行程"""
    service = TripService(db)
    deleted = await service.delete(str(current_user.id), trip_id)
    if not deleted:
        raise HTTPException(status_code=404, detail="行程不存在")
    return {"message": "行程已删除"}


@router.post("/{trip_id}/generate", response_model=TripGenerateResponse)
async def generate_trip_plan(
    trip_id: str,
    payload: TripGenerateRequest = TripGenerateRequest(),
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """调用 Agent 为指定行程生成 / 重新生成完整计划"""
    service = TripService(db)
    outcome = await service.generate_plan(
        str(current_user.id), trip_id, payload.extra_requirements
    )
    if not outcome:
        raise HTTPException(status_code=404, detail="行程不存在")

    result = outcome["result"]
    trip = await service.get(str(current_user.id), trip_id)

    return TripGenerateResponse(
        trip=_to_out(trip),
        message=result.get("response") or "行程已生成",
        suggested_actions=result.get("suggested_actions", []),
    )


@router.get("/{trip_id}/days", response_model=list[ItineraryDayOut])
async def get_trip_days(
    trip_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """获取每日行程"""
    service = TripService(db)
    trip = await service.get(str(current_user.id), trip_id)
    if not trip:
        raise HTTPException(status_code=404, detail="行程不存在")
    return _to_out(trip).days
