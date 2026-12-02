# TravelAI 旅行智脑

基于 **LLM · Agent · RAG · LangGraph / Spring AI** 的智能旅行规划系统。用户用一句自然语言描述旅行需求，系统经过「需求解析 → 景点检索 → 天气查询 → 行程编排 → 路线优化 → 结果回复」六个 Agent 节点，输出一份可直接落库、可编辑、可导出的多日行程。


>
> 后端提供两套**接口完全对等**的实现：`backend/`（Python FastAPI + LangGraph，默认 8000）和 `backend-java/`（Java 21 + Spring Boot + Spring AI，默认 8080）。两套后端**不要同时启动**，共用同一份 SQLite 数据库与 JSON 向量库，切换后数据无缝衔接。

## 功能特性

- 🎯 **智能行程规划**：根据目的地、日期、人数、预算与旅行风格自动生成每日行程
- 💡 **信息不全也能推荐**：用户只给“1 人、2000 元、心情不好、想看海”这类信息时，按人数 / 预算 / 心情 / 兴趣从知识库推荐 2–3 个目的地，并给出 3 天 2 晚的预算估算；信息补全后再排详细行程
- 🧠 **多轮上下文继承**：前端会把最近 8 条消息一起发送，后端也会读取会话历史；“我想去丽江”后只回“1 人，两千”，也能接着按丽江排行程
- 🤖 **多阶段 Agent 工作流**：LangGraph 编排六个节点，流程可读、结果可复现
- 📚 **RAG 知识增强**：景点描述与旅行攻略向量化检索，检索依据会显示在回答下方，并注入 LLM Prompt，降低模型幻觉
- 🧭 **RAG 优先 + POI 补足**：知识库有该城市景点就直接用；完全没有时才调用高德 POI，并把结果写入 SQLite 景点库和向量知识库，同一城市后续直接命中本地，不再重复请求高德；`丽江、大理` 这类多城市目的地会按城市拆分检索后合并去重
- 🔎 **真实语义嵌入**：配置 Qwen Key 时调用 `text-embedding-v4`（1024 维）；未配置时自动降级为本地 HashingEmbeddings
- 🌤️ **真实天气**：接入 Open-Meteo（全球、免 Key），按行程日期返回真实预报；超出 16 天预报窗口或网络异常时回落到演示数据
- 🗺️ **真实道路路线**：接入 OSRM 公共路由，按真实道路计算景点间距离与驾车耗时（1.5 km 内按步行估算），失败时回落到 Haversine 估算
- 💬 **连续对话**：支持追问、重新规划与偏好调整，对话记忆可使用 Redis
- 📱 **移动端响应式**：同一套 Vue3 代码同时适配桌面与手机，360–430px 无横向滚动；导航、聊天、行程详情、创建表单、个人中心均可用
- 📄 **行程管理**：行程落库、地图可视化、Markdown 导出、一键导入对话生成的计划
- 🧪 **开箱即用**：未配置任何 API Key 时自动进入演示模式（Mock LLM），本地即可跑通全链路

## 技术栈

| 层级 | 技术 |
| --- | --- |
| Python 后端 | FastAPI、Uvicorn、Pydantic v2 |
| Java 后端（可选） | Java 21、Spring Boot 3.5.6、Spring AI 1.1.2、JdbcTemplate、Maven |
| 数据库 | SQLAlchemy 2.0（异步）/ JdbcTemplate、SQLite / PostgreSQL、Alembic |
| Agent | Python：LangGraph、LangChain；Java：Spring AI ChatClient + 六阶段编排 |
| RAG | LangChain Embeddings / 自研 OpenAI-compatible Embedding 客户端、`text-embedding-v4`、本地哈希兜底、JSON 向量库 |
| 认证 | JWT（python-jose / 手写 HS256，跨语言互通）、bcrypt |
| 缓存 / 记忆 | Redis（不可用时自动降级为进程内存储） |
| 前端 | Vue 3、TypeScript、Vite、Pinia、Vue Router、Arco Design Vue、ECharts |
| 部署 | Docker、docker-compose、Nginx |

## 目录结构

```
travelai/
├── backend/
│   ├── app/
│   │   ├── main.py                 # FastAPI 入口（CORS、路由、启动初始化）
│   │   ├── config.py               # 配置（pydantic-settings）
│   │   ├── database.py             # 异步引擎、GUID 类型、会话与建表
│   │   ├── celery_app.py           # Celery（可选）
│   │   ├── models/                 # SQLAlchemy 模型
│   │   │   ├── user.py
│   │   │   ├── trip.py             # Trip / ItineraryDay / ItinerarySpot
│   │   │   ├── spot.py
│   │   │   └── booking.py
│   │   ├── schemas/                # Pydantic 模型
│   │   │   ├── user.py
│   │   │   ├── trip.py
│   │   │   └── agent.py
│   │   ├── api/                    # 路由
│   │   │   ├── auth.py
│   │   │   ├── trips.py
│   │   │   ├── spots.py
│   │   │   └── agent.py
│   │   ├── agent/
│   │   │   ├── state.py            # AgentState / IntentType / TravelStyle
│   │   │   ├── nodes.py            # 六个节点
│   │   │   ├── graph.py            # LangGraph 图与运行入口
│   │   │   ├── planner.py          # 结构化行程编排（按天/时间/交通/费用）
│   │   │   ├── memory.py           # 对话记忆（Redis → 内存兜底）
│   │   │   └── tools/
│   │   │       ├── spot_tools.py
│   │   │       ├── poi_tools.py     # 高德 POI 补足与城市校验
│   │   │       ├── weather_tools.py
│   │   │       ├── route_tools.py
│   │   │       └── booking_tools.py
│   │   ├── rag/
│   │   │   ├── embeddings.py       # OpenAI 嵌入 / 本地哈希嵌入
│   │   │   ├── vectorstore.py      # Chroma / 轻量向量库
│   │   │   └── chain.py            # 景点与攻略检索
│   │   ├── llm/client.py           # 多供应商 LLM + Mock + 失败降级
│   │   ├── services/               # 行程 / 景点业务逻辑
│   │   └── utils/                  # 认证、通用工具
│   ├── data/spots_seed.json        # 景点种子数据（31 条，7 个城市）
│   ├── scripts/
│   │   ├── init_db.py
│   │   └── seed_data.py            # 导入景点 + 建向量库 + 演示账号
│   ├── tests/
│   ├── requirements.txt
│   ├── requirements-rag.txt       # 可选：Chroma 向量库
│   ├── pytest.ini
│   └── Dockerfile
├── backend-java/                   # Java + Spring AI 对等实现（可选，默认 8080）
│   ├── src/main/java/com/travelai/
│   │   ├── config/                 # 数据路径、.env 加载、Spring 配置
│   │   ├── security/               # 手写 HS256 JWT、鉴权过滤器
│   │   ├── repo/                   # JdbcTemplate 数据访问（用户/景点/行程/对话）
│   │   ├── service/                # Agent 六阶段、RAG、天气、OSRM、高德、Planner
│   │   ├── web/                    # 与 Python 完全一致的 REST Controller
│   │   └── db/                     # SQLite 初始化、JSON/时间工具
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   ├── schema.sql
│   │   └── data/                   # 景点/攻略种子 JSON
│   └── pom.xml
├── frontend/
│   ├── src/
│   │   ├── api/                    # axios 封装与接口
│   │   ├── components/             # AuthModal / SpotMap / ItineraryTimeline
│   │   ├── views/                  # Home / AIChat / TripCreate / TripDetail / TripPlan / Profile
│   │   ├── stores/                 # Pinia：auth / trip
│   │   ├── router/
│   │   ├── types/
│   │   ├── styles/main.css
│   │   ├── App.vue
│   │   └── main.ts
│   ├── package.json
│   ├── vite.config.ts
│   ├── nginx.conf
│   └── Dockerfile
├── docker-compose.yml
├── docker-compose.prod.yml
├── .env.example
└── README.md
```

## 快速开始

### 1. 后端

```bash
cd backend

# 创建虚拟环境（Windows）
python -m venv venv
# PowerShell 激活：.\venv\Scripts\Activate.ps1
# cmd 激活：venv\Scripts\activate.bat
# macOS / Linux：source venv/bin/activate

pip install -r requirements.txt

# 可选：安装 Chroma 向量库（Windows 上无需 MSVC，需 0.5.23+）
# pip install -r requirements-rag.txt

# 配置环境变量
copy .env.example .env      # Windows
# cp .env.example .env      # macOS / Linux

# 初始化数据库 + 导入景点种子数据 + 创建演示账号
python scripts/init_db.py
python scripts/seed_data.py

# 启动服务
uvicorn app.main:app --reload --port 8000
```

> PowerShell 小提示：如果不激活虚拟环境，直接调用解释器必须写成 `.\venv\Scripts\python.exe`，
> 少了开头的 `.\`，PowerShell 会把 `venv\Scripts\python.exe` 当成模块名并报
> `CouldNotLoadModule`（不会执行任何 Python 代码）。

启动后访问：

- API 文档：<http://localhost:8000/docs>
- 健康检查：<http://localhost:8000/health>

首次启动时若未执行 `seed_data.py`，应用也会自动导入景点种子数据（`DEMO_AUTO_SEED=true`），
但演示账号 `demo / demo123` 需要运行一次 `python scripts/seed_data.py` 才会创建。

### 1-B. Java 后端（可选，Spring Boot + Spring AI）

要求 **JDK 21** 与 **Maven 3.6+**。Java 后端与 Python 后端接口一致，默认端口 `8080`，并默认复用 `backend/` 下的 SQLite 数据库、`data/vectorstore` 向量库和 `.env` 配置。

```bash
cd backend-java
mvn package
java -jar target/travelai-backend-java-1.0.0.jar
```

启动后：

- 健康检查：<http://localhost:8080/health>
- API 前缀：<http://localhost:8080/api/v1>

常用启动参数（命令行参数优先级高于 `.env`）：

```bash
# 强制演示模式，不调用真实模型
java -jar target/travelai-backend-java-1.0.0.jar --AI_MOCK=true

# 从项目根启动时显式指定共享数据目录
java -jar backend-java/target/travelai-backend-java-1.0.0.jar --travelai.data-dir=backend
```

说明：

- Java 会按 `../backend/.env` → `./.env` → 固定绝对路径的顺序加载 Python 的配置，Qwen / 高德 / JWT 等 Key 不需要重复填写。
- 两套后端**不要同时运行**：SQLite 与 JSON 向量库都是单写模型，切换时先停止当前后端再启动另一套。
- Python 生成的 JWT 可以被 Java 校验，Java 生成的 JWT 也能被 Python 校验；两套后端使用相同的 bcrypt 密码哈希，已有账号可直接登录。
- 真实模型模式依赖 Qwen / OpenAI 兼容接口；调用失败会记录日志并自动降级到规则 Mock，不会让请求直接报错。

### 2. 前端

```bash
cd frontend
npm install
npm run dev
```

访问 <http://localhost:5173>，开发环境下 Vite 会把 `/api` 代理到 `http://127.0.0.1:8000`。

用 Java 后端时，保持 Java 在 `8080` 运行，改用：

```bash
npm run dev:java
```

此时 Vite 会把 `/api` 代理到 `http://127.0.0.1:8080`；`npm run dev` / `npm run dev:python` 仍然指向 Python `8000`。生产部署时只需让反向代理的 `/api` 指向当前启用的那一套后端。

演示账号：**demo / demo123**（也可直接注册新账号）。

### 3. 移动端适配

前端是响应式 Web，不需要单独打包 App，同一套代码在浏览器里按屏幕宽度自动切换：

| 断点 | 行为 |
| --- | --- |
| `≤ 860px` | 顶部导航收成汉堡按钮 + 右侧抽屉（首页/智能规划/我的行程、登录/退出）；隐藏用户名和副标题 |
| `≤ 768px` | 页面标题、卡片间距收紧；聊天输入区适配底部安全区 |
| `≤ 640px` | 隐藏页脚；首页 Hero 上下留白缩小、CTA 纵向全宽；行程详情操作按钮换行均分 |
| `≤ 560px` | 创建行程表单变单列，风格选择两列，操作按钮全宽 |
| `≤ 480px` | 聊天页操作按钮只显示图标；消息气泡 82% 宽，RAG/天气卡纵向排列；个人中心行程卡改为上下堆叠 |
| `≤ 380px` | 进一步压缩 header 登录按钮、隐藏用户下拉箭头 |

验证方式：在 Chrome DevTools 里用 `390×844`、`360×800` 设备模拟，确认 `innerWidth == document.scrollWidth == body.scrollWidth`（无横向滚动），再切回 `1280×800` 检查桌面布局不受影响。

## 配置说明

后端配置位于 `backend/.env`，全部字段见 `backend/.env.example`。最关键的几项：

| 变量 | 说明 | 默认 |
| --- | --- | --- |
| `DATABASE_URL` | 数据库连接串 | `sqlite+aiosqlite:///./travelai.db` |
| `SECRET_KEY` | JWT 签名密钥，生产必须修改 | 开发用默认值 |
| `LLM_PROVIDER` | `deepseek` / `openai` / `qwen` | `deepseek` |
| `MOCK_LLM` | 是否强制演示模式；留空时按是否配置 Key 自动判断 | 自动 |
| `DEEPSEEK_API_KEY` 等 | 真实模型 Key | 空 |
| `VECTOR_STORE_TYPE` | `simple`（内置 JSON 向量库，最稳）；可改 `chroma` | `simple` |
| `EMBEDDING_PROVIDER` | `qwen` / `openai` / `hashing`（auto 自动判断） | `qwen` |
| `EMBEDDING_MODEL` | 在线嵌入模型；Qwen 兼容接口用 `text-embedding-v4` | `text-embedding-v4` |
| `REDIS_URL` | 对话记忆；连不上时自动降级内存 | `redis://localhost:6379/0` |
| `WEATHER_API_KEY` | 天气服务 Key；为空时使用演示天气 | 空 |
| `WEATHER_PROVIDER` | 天气数据源：`open-meteo`（真实预报，免 Key）/ `mock`（强制演示） | `open-meteo` |
| `AMAP_API_KEY` | 高德 **Web 服务** Key（不是 JS API Key）；`/v3/place/text` 检索 POI | 空 |
| `AMAP_POI_ENABLED` | 是否允许知识库无结果时调用高德补足 | `true` |
| `AMAP_POI_LIMIT` | 单城市首次补足的候选景点数量上限 | `12` |

**关于演示模式**：没有配置任何 LLM Key 时，`MockLLMClient` 会用规则抽取目的地、日期、人数、预算、风格，
并生成可读的行程文案；结构化行程、路线优化、费用估算仍由真实算法完成，因此整条链路都能跑通。
配置 Key 后自动切换到真实模型；真实调用失败时也会自动降级，避免页面直接报错。

切换 PostgreSQL：

```env
DATABASE_URL=postgresql+asyncpg://postgres:postgres@localhost:5432/travelai
```

（`GUID` 类型会自动在 PostgreSQL 使用原生 UUID，在 SQLite 使用 CHAR(36)。）

## Agent 工作流

```
parse_requirements
    ├─ 有目的地 → search_spots → fetch_weather → generate_itinerary → optimize_route → generate_response
    └─ 无目的地但有预算/人数/心情/偏好 → recommend_destinations → generate_response
```

| 节点 | 职责 | 关键实现 |
| --- | --- | --- |
| `parse_requirements` | 抽取目的地 / 日期 / 预算 / 人数 / 风格 / 心情 / 兴趣，并识别意图 | LLM JSON + 规则兜底；城市名归一化；最近对话继承 |
| `recommend_destinations` | 信息不全时先给目的地建议 | 知识库全库检索 + 城市预算/标签匹配；按 3 天 2 晚估算，超预算会标注 |
| `search_spots` | RAG 召回候选景点，附评分、门票、建议时长 | 知识库为空时检查 SQLite；本地也没有才调用高德 POI，结果写回景点库 + 向量库，并标注来源 |
| `fetch_weather` | 行程期间天气预报与出行建议 | 真实 API 或按城市气候生成演示数据 |
| `generate_itinerary` | LLM 生成可读攻略 + 确定性结构化编排 | `planner.py` 按天分配、时间轴、午餐避让 |
| `optimize_route` | 按经纬度最近邻排序，回填每段交通 | Haversine + 30km/h 估算 |
| `generate_response` | 组织最终回复与建议操作 | 文案缺失时由结构化计划生成 Markdown |

## API 一览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/auth/register` | 注册并返回 Token |
| POST | `/api/v1/auth/login` | 登录（兼容 JSON 与表单） |
| POST | `/api/v1/auth/token` | OAuth2 表单令牌（供 /docs 使用） |
| GET | `/api/v1/auth/me` | 当前用户 |
| PATCH | `/api/v1/auth/me` | 更新资料 / 旅行偏好 |
| GET | `/api/v1/trips` | 我的行程列表 |
| POST | `/api/v1/trips` | 创建行程 |
| POST | `/api/v1/trips/import` | 导入 Agent 生成的计划 |
| GET | `/api/v1/trips/{id}` | 行程详情（含每日与景点） |
| PATCH | `/api/v1/trips/{id}` | 更新行程 |
| DELETE | `/api/v1/trips/{id}` | 删除行程 |
| POST | `/api/v1/trips/{id}/generate` | 生成 / 重新生成行程 |
| GET | `/api/v1/trips/{id}/days` | 每日行程 |
| GET | `/api/v1/spots` | 景点搜索（城市 / 类别 / 关键词） |
| GET | `/api/v1/spots/cities` | 有数据的城市 |
| GET | `/api/v1/spots/recommend` | 按城市与风格推荐 |
| GET | `/api/v1/spots/{id}` | 景点详情 |
| POST | `/api/v1/agent/chat` | 与 Agent 对话（一次性返回） |
| POST | `/api/v1/agent/chat/stream` | 与 Agent 对话（SSE 流式返回，前端默认使用） |
| GET | `/api/v1/agent/history` | 对话历史 |
| DELETE | `/api/v1/agent/history` | 清空对话历史 |

### 流式输出（SSE）

前端发送 `POST /api/v1/agent/chat/stream`，请求体与普通对话一致：`{ "message": "...", "context": { "conversation": [...] } }`，响应为 `text/event-stream`。

| 事件 | 数据 | 说明 |
| --- | --- | --- |
| `status` | `{"stage":"生成每日行程"}` | 当前处理阶段；前端用它替换本地模拟的阶段提示 |
| `delta` | `{"text":"..."}` | 正文增量，前端逐段追加到同一条助手消息 |
| `done` | 完整 `AgentResponse` | 结束时下发最终正文与行程、天气、RAG、建议操作等元数据 |
| `error` | `{"message":"..."}` | 流式过程中出现异常 |

两套后端行为一致：模型支持 token 流时直接转发；若当前分支没有 token（推荐、闲聊、兜底回复）或模型只返回整段文本，则在最终结果确定后按行/字符补发 `delta`，前端仍有打字机效果。Java 侧异步请求超时已放宽到 300 秒，避免真实模型首 token 较慢时连接被提前中断。

聊天消息、loading、流式内容和生成阶段都保存在 Pinia 的 `chat` store 中，因此从智能规划切到首页、个人中心等页面再返回时，正在生成的回复不会丢失，也会继续写回同一会话；只有首次进入聊天页才会拉取后端历史。


## 数据库设计

| 表 | 说明 |
| --- | --- |
| `users` | 用户、偏好（JSONB）、风险偏好 |
| `trips` | 行程、预算、状态、需求与生成结果 |
| `itinerary_days` | 每日行程（主题、摘要、天气） |
| `itinerary_spots` | 每日景点（顺序、起止时间、交通、费用） |
| `spots` | 景点库（坐标、评分、门票、标签、开放时间） |
| `bookings` | 机票 / 酒店 / 门票预订记录（预留） |

## 测试

```bash
cd backend
pytest -q
```

覆盖 Agent 意图识别、路线优化、结构化编排、Mock 需求抽取、RAG 检索与 API 冒烟。

## 本机验证记录（2026-11-26）

在 Windows + Python 3.12 + Node 22 环境做过完整验证：

| 验证项 | 命令 | 结果 |
| --- | --- | --- |
| 后端单元测试 | `pytest -q` | **8 passed** |
| 依赖安装 | `pip install -r requirements.txt`（Python 3.12 全新 venv） | **通过**，无需 MSVC |
| 前端类型检查与构建 | `npm run build`（vue-tsc + vite） | **通过**，产物在 `frontend/dist` |
| 服务启动 | `uvicorn app.main:app --port 8000` | 成功，自动导入 31 条景点 + 8 条攻略并写入向量库 |
| 健康检查 | `GET /health` | `{"status":"ok","llm_mode":"qwen","database":"sqlite+aiosqlite"}` |
| RAG 检索 | 东京 · 寺庙 · 夜景 | 召回 10 个景点（浅草寺 0.64、东京国立博物馆 0.60、东京塔 0.60）、2 条攻略 |
| RAG 可观测 | `POST /agent/chat` 响应里的 `rag` | 返回 `store / embedding / spots / guides / poi_source`，前端显示“RAG 检索依据”和景点来源 |
| 高德 POI 补足 | 桂林（知识库外城市）首次规划 | 高德召回 10 个可用景点，写入 SQLite + 向量库，`rag.poi_source=amap` |
| 知识库优先 | 桂林第二次规划 | 直接命中向量库，未再次调用高德；景点仍带“高德”来源标记 |
| 注册 / 当前用户 | `POST /auth/register`、`GET /auth/me` | 通过 |
| Agent 对话 | 「我想去日本东京，12月5号到9号，2人，预算2万」 | 识别为 `trip_plan`，生成 **5 天**计划（每天 1/3/2/2/2 个景点） |
| 创建→生成→查询 | `POST /trips` → `POST /trips/{id}/generate` → `GET /trips/{id}` | 5 天行程落库，预估总花费 23300 元，`/days` 返回 5 天 |
| 鉴权 | 未带 Token 访问 `/trips` | 返回 401 |
| 景点接口 | `/spots/cities`、`/spots/recommend` | 种子 7 城 31 条；桂林高德补足并回写后为 8 城 41 条 |
| 移动端布局 | Chrome 设备模拟 390×844 / 360×800 | 首页、导航抽屉、聊天、行程详情、创建表单、个人中心均无横向滚动，聊天输入区完整可见 |
| 桌面回归 | Chrome 1280×800 | 首页、聊天页布局正常，桌面导航保持展开 |
| Java 构建 | `cd backend-java && mvn -DskipTests package` | **BUILD SUCCESS**，产物 `target/travelai-backend-java-1.0.0.jar` |
| Java 启动与共享数据 | `java -jar ...`（工作目录 `backend-java`） | 读取 `backend/travelai.db` 与 `backend/data/vectorstore`，`/health` 返回 `{"status":"ok","llm_mode":"qwen","database":"sqlite"}` |
| Java 登录兼容 | `POST /api/v1/auth/login`（demo / demo123） | 通过，能验证 Python 已写入的 bcrypt 哈希 |
| JWT 跨语言 | Python `python-jose` ↔ Java 手写 HS256 | Java 接受 Python Token（`/auth/me` 200）；Python `jose.jwt.decode` 可解出 Java Token 的 `sub` |
| 数据互读 | Java 建行程 → Python 读取/删除；Python 建行程 → Java 读取/删除 | 双向通过，标题/目的地/日期/预算/状态/创建时间均正常 |
| Java Agent（真实模型） | `POST /api/v1/agent/chat`（东京 3 日） | Spring AI 调用成功，返回 863 字行程；RAG 在线嵌入 `OpenAIEmbeddings / text-embedding-v4`，召回 10 个景点 |
| Java Agent（Mock） | `--AI_MOCK=true` | 识别 `trip_plan`，生成 5 天结构化计划，RAG `poi_source=knowledge_base` |
| Java 行程闭环 | 创建/生成/详情/列表/删除；导入/改名 | 全部通过；导入后 `days` 落库，删除返回“行程已删除” |
| Java 鉴权 | 无 Token 请求 `/api/v1/trips` | 返回 **401** |

> 本机注意：若命令行里的 `python` 指向其他运行时（本机曾出现 stdlib 损坏、`pip` 不可用），
> 请用完整路径创建虚拟环境，例如 `D:\python\python.exe -m venv venv`，之后统一用 `venv\Scripts\python.exe`。
> Chroma 未启用时使用内置 JSON 向量库；本机安装 Chroma 1.5.9 后其 HNSW 原生索引在 Windows 上崩溃，因此默认 `VECTOR_STORE_TYPE=simple`。真实语义嵌入不受影响。

## Docker 部署

```bash
copy .env.example .env    # 填入 SECRET_KEY 与模型 Key（可选）
docker-compose up -d
```

- 前端：<http://localhost:5173>
- 后端：<http://localhost:8000>
- PostgreSQL / Redis 随编排启动

生产环境使用 `docker-compose.prod.yml`（关闭 reload、前端 80 端口、后端多 worker）。

## 与文档实现的差异（为可运行性所做的调整）

文档给出的是核心代码片段，部分依赖旧版本或存在明显运行问题，本实现在保持架构与接口不变的前提下做了修正：

1. **异步 SQLite URL**：`sqlite:///` 改为 `sqlite+aiosqlite:///`，否则 `create_async_engine` 无法启动；SQLite 分支不再传 `pool_size`。
2. **UUID 跨库兼容**：文档使用 `postgresql.UUID`，在 SQLite 下会直接报错；改用自定义 `GUID` 类型。
3. **`RAGChain` 向量库构造**：文档中 `Chroma().client` 无法工作；改为统一的 `get_vectorstore()`，并支持 Chroma 缺失时降级。
4. **Chroma 元数据**：`tags`、`ticket_info` 等列表/字典不能直接写入 Chroma，已序列化为标量，读取时还原。
5. **天气模拟数据**：原 `random.randint(*temp_range[1:])` 只传一个参数会抛异常，已修正为区间随机。
6. **`agent/memory.py`、`llm/client.py`、`services/*`、`scripts/*` 等缺失模块**：按文档结构补齐。
7. **新增 `planner.py`**：文档只让 LLM 返回 Markdown，前端无法渲染结构化行程；新增确定性编排，同时保留 Markdown 文案。
8. **`compare` 类死代码/未导入函数**（如 `clear_conversation_history`、`get_current_user`）已补齐为真实实现。
9. **前端 ECharts 地图**：文档使用 `map: 'japan'` 但未注册地图 JSON，改为按经纬度绘制的散点 + 路径图，任何城市都能显示。
10. **前端安全渲染**：Markdown 使用 `v-html`，已先转义 HTML 再应用有限 Markdown 规则，避免 XSS。
11. **真实天气 / 路线数据**：文档只给了模拟天气与 Haversine 估算。本实现接入 Open-Meteo（真实预报）与 OSRM（真实道路距离/耗时），均免 Key、全球覆盖；网络失败自动回落原有算法。
12. **知识库外城市补足**：新增 `AmapPOITool`，知识库完全无结果时才调用高德 Web 服务 POI 检索；结果标准化后写入 SQLite 与向量库，实现“只查一次、后续本地命中”，并在 RAG 检索依据里标注来源。

## 常见问题

**Q：不填 API Key 能用吗？**
能。`MOCK_LLM` 自动启用，需求解析与行程文案由规则生成，结构化行程和路线优化都是真实计算。

**Q：天气和路线是真实的吗？需要高德 Key 吗？**
不需要高德 Key。天气来自 Open-Meteo 真实预报（全球可用，免 Key），路线距离/耗时来自 OSRM 真实道路计算。
两点限制：天气只覆盖未来 16 天（更远的日期自动回落演示数据）；路线是驾车自由流时间，不含实时拥堵，1.5 km 内按步行估算。

**Q：高德 POI 什么时候调用？会不会每次都查？**
只有向量知识库和 SQLite 景点库都没有该城市数据时才调用一次。高德结果会先按 `cityname` 校验城市、过滤掉餐饮/购物/市民公园等非景点 POI，再写入 SQLite 与向量库；后续同城请求直接走本地知识库。界面“RAG 检索依据”会显示 `景点来源：高德补足（已写入知识库）`，景点标签带“高德”。
注意：高德 Web 服务主要覆盖中国大陆，境外城市（如东京）通常没有有效 POI 返回，此时仍依赖种子知识库。

**Q：搜索“丽江、大理”为什么之前召回 0 个景点？**
此前把整串“丽江、大理”当成单个 `city` 过滤，而知识库里城市字段是“丽江”“大理”两条独立值，所以过滤不到。现在 Python 与 Java 两端都会按 `、,，/|+` 拆分城市，逐城市检索景点与攻略，再按 id 去重合并；天气用首个城市取预报，并提示“天气数据以丽江为准”。修复后该查询稳定召回 6 个景点、2 条攻略。

**Q：Java 端天气一直显示“演示数据”？**
本机 Java 优先解析 IPv6 访问 Open-Meteo 会超时。`TravelAiApplication` 已固定 `java.net.preferIPv4Stack=true`，重新打包后无需额外启动参数即可返回真实预报；若仍回落演示数据，通常是日期超出未来 16 天或网络临时不可达。

**Q：只发“1 人，两千”会发生什么？**
不会再回“没有景点数据”。系统会识别出人数 1、预算 2000，按 3 天 2 晚、不含往返大交通估算，推荐几个预算内的方向（如丽江、大理、桂林），并给出总花费与适合的理由。预算按“总预算”理解；如果写“人均 2000”，则按人均再乘人数。

**Q：上一轮说了目的地，下一轮只补人数/预算，会丢目的地吗？**
不会。前端每次请求会带最近 8 条消息，后端也会读取会话历史；真实 LLM 会从上下文继承城市，规则兜底也会从历史用户消息里找最近城市。因此“我想去丽江玩 3 天”后只发“1 人，两千”，会继续按丽江生成行程。

**Q：心情和“想看什么”怎么用？**
解析层会抽取 `mood`（如想放松、想被治愈）和 `interests`（海景、古城、美食、自然风光、拍照、亲子等），推荐时按城市标签匹配，再把预算可行性加权。若新一轮明确提了新的“想看什么”但没有写城市，系统会重新推荐，而不会硬套上一轮目的地。推荐的城市花费是估算值，不含出发地往返大交通，最终以实际票价和住宿为准。

**Q：Chroma 安装失败 / 不想装？**
`requirements.txt` 默认不装 Chroma，系统使用内置 JSON 向量库，检索、持久化与真实 Embedding 都完整可用。
需要 Chroma 时执行 `pip install -r requirements-rag.txt`，并把 `VECTOR_STORE_TYPE` 改成 `chroma`。注意：部分 Windows + Python 3.12 环境下 Chroma 1.x 的 HNSW 原生索引会崩溃，本机默认 `simple` 是更稳的选择。
Windows 上 `chromadb<0.5` 会触发 `chroma-hnswlib` 源码编译（需要 MSVC），因此依赖文件已限定到有预编译包的版本。

**Q：Redis 没启动？**
对话记忆会自动降级到进程内存储，重启后历史消失，但不影响行程数据（行程在数据库中）。

**Q：前端 401？**
Token 过期或 `SECRET_KEY` 变更导致签名失效，重新登录即可。

**Q：行程页没有地图？**
景点需要经纬度；种子数据均带坐标，自定义景点若缺少坐标则无法绘制。

## 免责声明

景点信息、天气、机票与酒店价格为演示数据或公开信息的近似值，仅用于产品原型与学习，不构成出行或消费建议。
