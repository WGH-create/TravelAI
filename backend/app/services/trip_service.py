"""行程业务逻辑"""

import logging
from datetime import datetime
from typing import Any, Dict, List, Optional, Tuple

from sqlalchemy import delete, func, select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.agent.graph import run_travel_agent
from app.models.spot import Spot
from app.models.trip import ItineraryDay, ItinerarySpot, Trip
from app.schemas.trip import TripCreate, TripUpdate

logger = logging.getLogger(__name__)

STYLE_LABELS = {
    "relaxed": "休闲度假",
    "adventurous": "探险挑战",
    "cultural": "文化探索",
    "family": "亲子游",
    "romantic": "蜜月情侣",
    "business": "商务旅行",
    "foodie": "美食之旅",
    "photography": "摄影采风",
}


def _trip_options():
    return selectinload(Trip.days).selectinload(ItineraryDay.spots).selectinload(
        ItinerarySpot.spot
    )


def trip_to_dict(trip: Trip) -> Dict[str, Any]:
    """把 Trip ORM 对象序列化为前端可直接消费的字典"""
    days = []
    for day in sorted(trip.days, key=lambda item: item.day_number):
        spots = []
        for item in sorted(day.spots, key=lambda entry: entry.order_index):
            spot = item.spot
            spots.append(
                {
                    "id": str(item.id),
                    "spot_id": str(item.spot_id),
                    "order_index": item.order_index,
                    "start_time": item.start_time,
                    "end_time": item.end_time,
                    "duration_minutes": item.duration_minutes,
                    "transport_to_next": item.transport_to_next,
                    "estimated_cost": item.estimated_cost,
                    "notes": item.notes,
                    "name": spot.name if spot else None,
                    "category": spot.category if spot else None,
                    "address": spot.address if spot else None,
                    "latitude": float(spot.latitude) if spot and spot.latitude is not None else None,
                    "longitude": float(spot.longitude) if spot and spot.longitude is not None else None,
                    "rating": float(spot.rating) if spot and spot.rating is not None else None,
                }
            )
        days.append(
            {
                "id": str(day.id),
                "day_number": day.day_number,
                "date": day.date,
                "theme": day.theme,
                "summary": day.summary,
                "weather_info": day.weather_info,
                "spots": spots,
            }
        )

    return {
        "id": str(trip.id),
        "title": trip.title,
        "destination": trip.destination,
        "start_date": trip.start_date,
        "end_date": trip.end_date,
        "budget": trip.budget or 0,
        "travelers": trip.travelers or 1,
        "status": trip.status,
        "requirements": trip.requirements or {},
        "generated_plan": trip.generated_plan,
        "created_at": trip.created_at,
        "updated_at": trip.updated_at,
        "days": days,
    }


class TripService:
    """行程服务"""

    def __init__(self, db: AsyncSession):
        self.db = db

    async def create(self, user_id: str, payload: TripCreate) -> Trip:
        """创建行程"""
        if payload.end_date < payload.start_date:
            payload.start_date, payload.end_date = (
                payload.end_date,
                payload.start_date,
            )

        trip = Trip(
            user_id=user_id,
            title=payload.title,
            destination=payload.destination,
            start_date=payload.start_date,
            end_date=payload.end_date,
            budget=payload.budget,
            travelers=payload.travelers,
            requirements=payload.requirements or {},
            status="planning",
        )
        self.db.add(trip)
        await self.db.commit()
        await self.db.refresh(trip)
        return trip

    async def list(
        self,
        user_id: str,
        status: Optional[str] = None,
        limit: int = 20,
        offset: int = 0,
    ) -> Tuple[List[Trip], int]:
        """获取用户的行程列表"""
        stmt = (
            select(Trip)
            .where(Trip.user_id == user_id)
            .options(_trip_options())
            .order_by(Trip.created_at.desc())
        )
        if status:
            stmt = stmt.where(Trip.status == status)

        count_stmt = select(func.count()).select_from(Trip).where(
            Trip.user_id == user_id
        )
        if status:
            count_stmt = count_stmt.where(Trip.status == status)
        total = int((await self.db.execute(count_stmt)).scalar() or 0)

        result = await self.db.execute(stmt.limit(limit).offset(offset))
        return list(result.unique().scalars().all()), total

    async def get(self, user_id: str, trip_id: str) -> Optional[Trip]:
        """获取行程详情（含每日安排）"""
        try:
            result = await self.db.execute(
                select(Trip)
                .where(Trip.id == trip_id, Trip.user_id == user_id)
                .options(_trip_options())
            )
        except Exception:  # noqa: BLE001 - 非法 UUID
            return None
        return result.unique().scalar_one_or_none()

    async def update(
        self, user_id: str, trip_id: str, payload: TripUpdate
    ) -> Optional[Trip]:
        """更新行程"""
        trip = await self.get(user_id, trip_id)
        if not trip:
            return None

        data = payload.model_dump(exclude_unset=True)
        if data.get("start_date") and data.get("end_date"):
            if data["end_date"] < data["start_date"]:
                data["start_date"], data["end_date"] = (
                    data["end_date"],
                    data["start_date"],
                )

        for key, value in data.items():
            setattr(trip, key, value)

        await self.db.commit()
        await self.db.refresh(trip)
        return trip

    async def delete(self, user_id: str, trip_id: str) -> bool:
        """删除行程"""
        trip = await self.get(user_id, trip_id)
        if not trip:
            return False
        await self.db.delete(trip)
        await self.db.commit()
        return True

    async def generate_plan(
        self,
        user_id: str,
        trip_id: str,
        extra_requirements: Optional[str] = None,
    ) -> Optional[Dict[str, Any]]:
        """调用 Agent 重新生成行程，并把结果落库"""
        trip = await self.get(user_id, trip_id)
        if not trip:
            return None

        style = (trip.requirements or {}).get("travel_style", "relaxed")
        style_label = STYLE_LABELS.get(style, style)
        message = (
            f"我想去{trip.destination}，{trip.start_date} 到 {trip.end_date}，"
            f"{trip.travelers} 人，预算 {trip.budget} 元，{style_label}风格。"
        )
        if extra_requirements:
            message += f" 补充要求：{extra_requirements}"

        result = await run_travel_agent(
            user_id=str(user_id),
            user_message=message,
            context={
                "destination": trip.destination,
                "start_date": trip.start_date,
                "end_date": trip.end_date,
                "budget": trip.budget,
                "travelers": trip.travelers,
            },
        )

        plan = result.get("plan")
        if plan:
            trip.generated_plan = plan
            trip.status = "planning"
            if plan.get("title"):
                trip.title = plan["title"]
            await self._persist_plan(trip, plan)
            await self.db.commit()
            await self.db.refresh(trip)

        return {"trip": trip, "result": result}

    async def import_plan(
        self, user_id: str, plan: Dict[str, Any]
    ) -> Optional[Trip]:
        """把对话中生成的计划导入为正式行程"""
        from app.utils.helpers import to_date

        start = to_date(plan.get("start_date"))
        end = to_date(plan.get("end_date"))
        if not start or not end:
            start = datetime.today().date()
            end = start

        trip = Trip(
            user_id=user_id,
            title=plan.get("title") or f"{plan.get('destination', '我的')} 行程",
            destination=plan.get("destination") or "目的地",
            start_date=start,
            end_date=end,
            budget=int(plan.get("budget") or 0),
            travelers=int(plan.get("travelers") or 1),
            status="planning",
            requirements={
                "travel_style": plan.get("travel_style", "relaxed"),
                "source": "agent",
            },
            generated_plan=plan,
        )
        self.db.add(trip)
        await self.db.flush()

        await self._persist_plan(trip, plan)
        await self.db.commit()
        await self.db.refresh(trip)
        return trip

    async def _persist_plan(self, trip: Trip, plan: Dict[str, Any]) -> None:
        """将结构化计划写入 itinerary_days / itinerary_spots"""
        # 清理旧数据
        result = await self.db.execute(
            select(ItineraryDay.id).where(ItineraryDay.trip_id == trip.id)
        )
        old_day_ids = list(result.scalars().all())
        if old_day_ids:
            # SQL 批量删除不会触发 ORM 级联，先清理子表
            await self.db.execute(
                delete(ItinerarySpot).where(ItinerarySpot.day_id.in_(old_day_ids))
            )
            await self.db.execute(
                delete(ItineraryDay).where(ItineraryDay.trip_id == trip.id)
            )
            await self.db.flush()

        # 只把存在的景点 ID 写入，避免外键失败
        plan_spot_ids = [
            spot.get("id")
            for day in plan.get("days", [])
            for spot in day.get("spots", [])
            if spot.get("id")
        ]
        known_ids = set()
        if plan_spot_ids:
            result = await self.db.execute(
                select(Spot.id).where(Spot.id.in_(plan_spot_ids))
            )
            known_ids = {str(value) for value in result.scalars().all()}

        from app.utils.helpers import to_date

        for day_payload in plan.get("days", []):
            day = ItineraryDay(
                trip_id=trip.id,
                day_number=int(day_payload.get("day_number") or 1),
                date=to_date(day_payload.get("date")) or trip.start_date,
                theme=day_payload.get("theme"),
                summary=day_payload.get("summary"),
                weather_info=day_payload.get("weather_info"),
            )
            self.db.add(day)
            await self.db.flush()

            for index, spot_payload in enumerate(day_payload.get("spots", [])):
                spot_id = str(spot_payload.get("id") or "")
                if spot_id not in known_ids:
                    continue
                self.db.add(
                    ItinerarySpot(
                        day_id=day.id,
                        spot_id=spot_id,
                        order_index=index,
                        start_time=spot_payload.get("start_time"),
                        end_time=spot_payload.get("end_time"),
                        duration_minutes=int(
                            spot_payload.get("duration_minutes") or 120
                        ),
                        transport_to_next=spot_payload.get("transport_to_next"),
                        estimated_cost=int(spot_payload.get("estimated_cost") or 0),
                        notes=spot_payload.get("notes"),
                    )
                )

        await self.db.flush()
