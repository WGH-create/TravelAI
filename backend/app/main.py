"""FastAPI 入口"""

import json
import logging
import os
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from app.api import api_router
from app.config import get_settings
from app.database import init_db

settings = get_settings()

logging.basicConfig(
    level=logging.DEBUG if settings.DEBUG else logging.INFO,
    format="%(asctime)s | %(levelname)-7s | %(name)s | %(message)s",
)
logger = logging.getLogger("travelai")

BASE_DIR = Path(__file__).resolve().parent.parent
SEED_FILE = BASE_DIR / "data" / "spots_seed.json"
GUIDE_SEED_FILE = BASE_DIR / "data" / "guides_seed.json"


def _collection_count(store) -> int:
    """兼容 Chroma 与内置 SimpleVectorStore 的数量统计"""
    try:
        if hasattr(store, "count"):
            return int(store.count())
        collection = getattr(store, "_collection", None)
        if collection is not None and hasattr(collection, "count"):
            return int(collection.count())
    except Exception:  # noqa: BLE001
        return 0
    return 0


async def bootstrap_seed_data() -> None:
    """首次启动时导入景点种子数据，并同步到向量库"""
    from app.rag.chain import RAGChain
    from app.services.spot_service import SpotService

    service = SpotService()
    if await service.count() == 0:
        logger.info("🌱 正在导入景点种子数据...")
        await service.seed_from_file(str(SEED_FILE))

    spots = await service.search_spots(limit=500)
    if not spots:
        return

    try:
        rag = RAGChain()
        if _collection_count(rag.vectorstore) == 0:
            await rag.add_spots(spots)
            logger.info(f"✅ 已把 {len(spots)} 个景点写入向量库")

        if GUIDE_SEED_FILE.exists() and _collection_count(rag.guide_store) == 0:
            guides = json.loads(GUIDE_SEED_FILE.read_text(encoding="utf-8"))
            added = await rag.add_guides(guides)
            logger.info(f"✅ 已把 {added} 条攻略写入向量库")
    except Exception as exc:  # noqa: BLE001
        logger.warning(f"⚠️ 向量库初始化失败: {exc}")


@asynccontextmanager
async def lifespan(app: FastAPI):
    logger.info("🚀 启动 TravelAI 后端服务")
    await init_db()
    if settings.DEMO_AUTO_SEED:
        try:
            await bootstrap_seed_data()
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ 种子数据初始化失败: {exc}")
    yield
    logger.info("👋 关闭 TravelAI 后端服务")


app = FastAPI(
    title=settings.APP_NAME,
    version=settings.APP_VERSION,
    description="TravelAI 旅行智脑 —— 基于 LLM / Agent / RAG / LangGraph 的智能旅行规划系统",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=settings.CORS_ORIGINS,
    allow_origin_regex=r"http://(localhost|127\.0\.0\.1):\d+",
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(api_router)


@app.get("/", tags=["系统"])
async def root():
    return {
        "name": settings.APP_NAME,
        "version": settings.APP_VERSION,
        "docs": "/docs",
        "llm_mode": "mock" if settings.use_mock_llm else settings.LLM_PROVIDER,
    }


@app.get("/health", tags=["系统"])
async def health():
    return JSONResponse(
        {
            "status": "ok",
            "llm_mode": "mock" if settings.use_mock_llm else settings.LLM_PROVIDER,
            "database": settings.DATABASE_URL.split("://")[0],
        }
    )
