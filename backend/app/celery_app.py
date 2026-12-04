"""Celery 应用（生产环境可选）"""

from app.config import get_settings

settings = get_settings()

try:
    from celery import Celery

    celery_app = Celery(
        "travelai",
        broker=settings.REDIS_URL,
        backend=settings.REDIS_URL,
    )
    celery_app.conf.update(
        task_serializer="json",
        result_serializer="json",
        accept_content=["json"],
        timezone="Asia/Shanghai",
        enable_utc=False,
    )
except ImportError:  # pragma: no cover - celery 未安装时允许应用正常启动
    celery_app = None
