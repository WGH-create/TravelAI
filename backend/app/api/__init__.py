"""API 路由包"""

from fastapi import APIRouter

from app.api import agent, auth, spots, trips

api_router = APIRouter()
api_router.include_router(auth.router)
api_router.include_router(trips.router)
api_router.include_router(spots.router)
api_router.include_router(agent.router)
