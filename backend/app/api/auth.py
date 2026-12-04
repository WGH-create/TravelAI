"""认证 API"""

import logging
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.security import OAuth2PasswordRequestForm
from sqlalchemy import or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.models.user import User
from app.schemas.user import Token, UserCreate, UserLogin, UserOut, UserUpdate
from app.utils.auth import (
    create_access_token,
    get_current_user,
    hash_password,
    verify_password,
)

router = APIRouter(prefix="/api/v1/auth", tags=["认证"])
logger = logging.getLogger(__name__)


async def _get_user_by_login(db: AsyncSession, login: str) -> Optional[User]:
    result = await db.execute(
        select(User).where(or_(User.username == login, User.email == login))
    )
    return result.scalar_one_or_none()


async def _authenticate(db: AsyncSession, login: str, password: str) -> User:
    user = await _get_user_by_login(db, login)
    if not user or not verify_password(password, user.password_hash):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="用户名或密码错误",
        )
    return user


def _build_token(user: User) -> Token:
    return Token(
        access_token=create_access_token(str(user.id)),
        token_type="bearer",
        user=UserOut.model_validate(user),
    )


@router.post("/register", response_model=Token, status_code=status.HTTP_201_CREATED)
async def register(payload: UserCreate, db: AsyncSession = Depends(get_db)):
    """用户注册"""
    existing = await _get_user_by_login(db, payload.username)
    if existing:
        raise HTTPException(status_code=400, detail="用户名已被占用")

    result = await db.execute(select(User).where(User.email == payload.email))
    if result.scalar_one_or_none():
        raise HTTPException(status_code=400, detail="邮箱已被注册")

    user = User(
        username=payload.username,
        email=payload.email,
        password_hash=hash_password(payload.password),
        preferences={},
    )
    db.add(user)
    await db.commit()
    await db.refresh(user)

    return _build_token(user)


@router.post("/login", response_model=Token)
async def login(request: Request, db: AsyncSession = Depends(get_db)):
    """
    用户登录。

    同时兼容 JSON（前端）与表单（curl -F / OAuth2）两种提交方式。
    """
    content_type = request.headers.get("content-type", "")
    username = password = ""

    if "application/json" in content_type:
        try:
            payload = await request.json()
        except Exception:  # noqa: BLE001
            payload = {}
        model = UserLogin.model_validate(payload) if payload else None
        if model:
            username, password = model.username, model.password
    else:
        form = await request.form()
        username = str(form.get("username") or "")
        password = str(form.get("password") or "")

    if not username or not password:
        raise HTTPException(status_code=400, detail="请输入用户名和密码")

    user = await _authenticate(db, username, password)
    return _build_token(user)


@router.post("/token", response_model=Token)
async def login_for_access_token(
    form_data: OAuth2PasswordRequestForm = Depends(),
    db: AsyncSession = Depends(get_db),
):
    """OAuth2 标准令牌端点（供 /docs 授权按钮使用）"""
    user = await _authenticate(db, form_data.username, form_data.password)
    return _build_token(user)


@router.get("/me", response_model=UserOut)
async def read_me(current_user: User = Depends(get_current_user)):
    """获取当前用户信息"""
    return UserOut.model_validate(current_user)


@router.patch("/me", response_model=UserOut)
async def update_me(
    payload: UserUpdate,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    """更新个人资料 / 旅行偏好"""
    data = payload.model_dump(exclude_unset=True)
    for key, value in data.items():
        setattr(current_user, key, value)

    await db.commit()
    await db.refresh(current_user)
    return UserOut.model_validate(current_user)
