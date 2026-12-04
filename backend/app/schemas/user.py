"""用户相关 Pydantic 模型"""

from datetime import datetime
from typing import Any, Dict, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, EmailStr, Field


class UserBase(BaseModel):
    """用户基础字段"""

    username: str = Field(..., min_length=2, max_length=50, description="用户名")
    email: EmailStr = Field(..., description="邮箱")


class UserCreate(UserBase):
    """注册请求"""

    password: str = Field(..., min_length=6, max_length=64, description="密码")


class UserLogin(BaseModel):
    """登录请求"""

    username: str = Field(..., description="用户名或邮箱")
    password: str = Field(..., description="密码")


class UserUpdate(BaseModel):
    """更新用户资料"""

    avatar_url: Optional[str] = Field(default=None, max_length=500)
    preferences: Optional[Dict[str, Any]] = None
    risk_level: Optional[str] = Field(default=None, max_length=20)


class UserOut(UserBase):
    """用户信息"""

    model_config = ConfigDict(from_attributes=True)

    id: UUID
    avatar_url: Optional[str] = None
    preferences: Dict[str, Any] = Field(default_factory=dict)
    risk_level: str = "moderate"
    created_at: datetime


class Token(BaseModel):
    """登录令牌"""

    access_token: str
    token_type: str = "bearer"
    user: UserOut
