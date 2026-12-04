"""测试环境变量（必须在导入 app 之前生效）"""

import os
import tempfile

_tmp_dir = tempfile.mkdtemp(prefix="travelai-test-")
os.environ.setdefault("DATABASE_URL", f"sqlite+aiosqlite:///{_tmp_dir}/test.db")
os.environ.setdefault("VECTOR_STORE_PATH", f"{_tmp_dir}/vectorstore")
os.environ.setdefault("MOCK_LLM", "true")
os.environ.setdefault("DEMO_AUTO_SEED", "false")
os.environ.setdefault("SECRET_KEY", "test-secret-key")
