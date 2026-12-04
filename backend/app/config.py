"""应用程序配置"""
from functools import lru_cache
from typing import List, Optional

from pydantic import field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """应用配置"""

    # 应用基础配置
    APP_NAME: str = "TravelAI"
    APP_VERSION: str = "1.0.0"
    DEBUG: bool = False

    # 数据库配置
    # 本地开发默认使用异步 SQLite；生产环境可切换为：
    # postgresql+asyncpg://user:pass@localhost:5432/travelai
    DATABASE_URL: str = "sqlite+aiosqlite:///./travelai.db"

    # Redis 配置（用于对话记忆，未配置时自动降级为进程内记忆）
    REDIS_URL: str = "redis://localhost:6379/0"

    # JWT 配置
    SECRET_KEY: str = "your-secret-key-change-in-production"
    ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 60 * 24 * 7  # 7 天

    # LLM 配置
    LLM_PROVIDER: str = "deepseek"  # openai / deepseek / qwen
    # 留空时自动进入演示模式（Mock LLM），不发起真实模型调用
    MOCK_LLM: Optional[bool] = None

    @field_validator("MOCK_LLM", mode="before")
    @classmethod
    def _empty_string_to_none(cls, value):
        """兼容 .env 中写成 `MOCK_LLM=` 的空值，按“未设置”处理"""
        if isinstance(value, str) and value.strip() == "":
            return None
        return value

    OPENAI_API_KEY: Optional[str] = None
    OPENAI_MODEL: str = "gpt-4"
    OPENAI_BASE_URL: str = "https://api.openai.com/v1"
    OPENAI_TEMPERATURE: float = 0.7
    OPENAI_MAX_TOKENS: int = 2000

    DEEPSEEK_API_KEY: Optional[str] = None
    DEEPSEEK_MODEL: str = "deepseek-chat"
    DEEPSEEK_BASE_URL: str = "https://api.deepseek.com/v1"

    QWEN_API_KEY: Optional[str] = None
    QWEN_MODEL: str = "qwen-max"
    QWEN_BASE_URL: str = "https://dashscope.aliyuncs.com/compatible-mode/v1"

    # RAG 配置
    EMBEDDING_PROVIDER: str = "auto"  # auto / qwen / openai / hashing
    EMBEDDING_MODEL: str = "text-embedding-v4"
    EMBEDDING_DIMENSION: int = 1024  # 本地离线嵌入维度（在线模型以实际返回为准）
    VECTOR_STORE_TYPE: str = "simple"  # chroma / simple（simple 为内置轻量向量库）
    VECTOR_STORE_PATH: str = "./data/vectorstore"

    # 外部 API 配置
    AMAP_API_KEY: Optional[str] = None  # 高德 Web 服务 Key
    AMAP_POI_ENABLED: bool = True  # 知识库无景点时，用高德 POI 补足并回写知识库
    AMAP_POI_LIMIT: int = 12  # 单城市首次补足的候选数量
    WEATHER_PROVIDER: str = "open-meteo"  # open-meteo / mock
    WEATHER_API_KEY: Optional[str] = None  # 天气 API
    FLIGHT_API_KEY: Optional[str] = None  # 机票 API

    # 演示数据
    DEMO_AUTO_SEED: bool = True  # 首次启动自动导入景点种子数据

    # CORS 配置
    CORS_ORIGINS: List[str] = [
        "http://localhost:5173",
        "http://127.0.0.1:5173",
        "http://localhost:3000",
    ]

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        case_sensitive=True,
        extra="ignore",
    )

    @property
    def has_llm_key(self) -> bool:
        """是否配置了任意一个真实 LLM 的 API Key"""
        return bool(
            self.OPENAI_API_KEY or self.DEEPSEEK_API_KEY or self.QWEN_API_KEY
        )

    @property
    def use_mock_llm(self) -> bool:
        """是否使用 Mock LLM"""
        if self.MOCK_LLM is not None:
            return self.MOCK_LLM
        return not self.has_llm_key


@lru_cache()
def get_settings() -> Settings:
    """获取配置（单例）"""
    return Settings()
