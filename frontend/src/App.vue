<template>
  <div class="app-shell">
    <header class="app-header">
      <div class="page-container header-inner">
        <router-link to="/" class="brand">
          <span class="brand-mark">T</span>
          <span class="brand-text">
            <strong>TravelAI</strong>
            <small>旅行智脑</small>
          </span>
        </router-link>

        <nav class="nav-links">
          <router-link to="/" class="nav-link">首页</router-link>
          <router-link to="/chat" class="nav-link">智能规划</router-link>
          <router-link to="/profile" class="nav-link">我的行程</router-link>
        </nav>

        <div class="header-actions">
          <template v-if="auth.isLoggedIn">
            <a-dropdown position="br">
              <button class="user-chip">
                <a-avatar :size="30" :image-url="auth.user?.avatar_url || undefined">
                  {{ (auth.user?.username || 'T').slice(0, 1).toUpperCase() }}
                </a-avatar>
                <span class="user-name">{{ auth.user?.username || '旅行者' }}</span>
                <icon-down />
              </button>
              <template #content>
                <a-menu @menu-item-click="handleMenu">
                  <a-menu-item key="profile">
                    <icon-user /> 个人中心
                  </a-menu-item>
                  <a-menu-item key="logout">
                    <icon-export /> 退出登录
                  </a-menu-item>
                </a-menu>
              </template>
            </a-dropdown>
          </template>
          <template v-else>
            <a-button type="primary" shape="round" @click="auth.openLogin()">
              登录 / 注册
            </a-button>
          </template>
          <a-button
            class="mobile-menu-btn"
            type="text"
            shape="circle"
            aria-label="打开导航"
            @click="mobileNavOpen = true"
          >
            <template #icon><icon-menu /></template>
          </a-button>
        </div>
      </div>
    </header>

    <main class="app-main">
      <router-view />
    </main>

    <footer class="app-footer">
      <div class="page-container footer-inner">
        <span>TravelAI 旅行智脑 · LLM + Agent + RAG + LangGraph</span>
        <span class="footer-meta">演示项目 · 行程数据仅供规划参考</span>
      </div>
    </footer>

    <AuthModal />

    <a-drawer
      v-model:visible="mobileNavOpen"
      placement="right"
      :width="280"
      :footer="false"
      title="导航"
    >
      <nav class="mobile-nav">
        <router-link to="/" class="mobile-nav-link" @click="mobileNavOpen = false">
          <icon-home /> 首页
        </router-link>
        <router-link to="/chat" class="mobile-nav-link" @click="mobileNavOpen = false">
          <icon-compass /> 智能规划
        </router-link>
        <router-link to="/profile" class="mobile-nav-link" @click="mobileNavOpen = false">
          <icon-user /> 我的行程
        </router-link>
      </nav>
      <div class="mobile-nav-footer">
        <div v-if="auth.isLoggedIn" class="mobile-user">
          <a-avatar :size="32" :image-url="auth.user?.avatar_url || undefined">
            {{ (auth.user?.username || 'T').slice(0, 1).toUpperCase() }}
          </a-avatar>
          <strong>{{ auth.user?.username || '旅行者' }}</strong>
        </div>
        <a-button
          v-if="auth.isLoggedIn"
          long
          status="danger"
          @click="handleMobileLogout"
        >
          退出登录
        </a-button>
        <a-button v-else long type="primary" @click="handleMobileLogin">
          登录 / 注册
        </a-button>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import AuthModal from '@/components/common/AuthModal.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const mobileNavOpen = ref(false)

function handleMenu(key: string) {
  if (key === 'profile') {
    router.push('/profile')
  } else if (key === 'logout') {
    auth.logout()
    Message.success('已退出登录')
    router.push('/')
  }
}

function handleMobileLogout() {
  mobileNavOpen.value = false
  handleMenu('logout')
}

function handleMobileLogin() {
  mobileNavOpen.value = false
  auth.openLogin()
}

watch(
  () => route.fullPath,
  () => {
    mobileNavOpen.value = false
  },
)

watch(
  () => route.query.auth,
  (value) => {
    if (value === '1') {
      auth.openLogin()
      const query = { ...route.query }
      delete query.auth
      router.replace({ path: route.path, query })
    }
  },
  { immediate: true },
)

onMounted(() => {
  auth.fetchMe()
  window.addEventListener('travelai:unauthorized', () => {
    auth.logout()
    Message.warning('登录已失效，请重新登录')
    router.push('/')
  })
})
</script>

<style scoped>
.app-header {
  position: sticky;
  top: 0;
  z-index: 30;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(12px);
  border-bottom: 1px solid var(--travel-border);
}

.header-inner {
  height: 64px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
}

.brand-mark {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  color: #fff;
  font-weight: 700;
  background: linear-gradient(135deg, #165dff, #14c9c9);
  box-shadow: 0 6px 14px rgba(22, 93, 255, 0.25);
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.1;
}

.brand-text strong {
  font-size: 16px;
  letter-spacing: 0.2px;
}

.brand-text small {
  font-size: 11px;
  color: var(--travel-sub);
}

.nav-links {
  display: flex;
  gap: 8px;
  flex: 1;
  justify-content: center;
}

.nav-link {
  padding: 7px 16px;
  border-radius: 999px;
  font-size: 14px;
  color: #4e5969;
  transition: all 0.2s ease;
}

.nav-link:hover {
  background: #f0f5ff;
  color: #165dff;
}

.nav-link.router-link-active {
  background: #e8f3ff;
  color: #165dff;
  font-weight: 600;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}

.mobile-menu-btn {
  display: none;
  flex-shrink: 0;
}

.mobile-nav {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.mobile-nav-link {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 44px;
  padding: 0 12px;
  border-radius: 10px;
  color: #4e5969;
  font-size: 15px;
}

.mobile-nav-link.router-link-active {
  background: #e8f3ff;
  color: #165dff;
  font-weight: 600;
}

.mobile-nav-footer {
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--travel-border);
}

.mobile-user {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  color: #1d2129;
  font-size: 14px;
}

.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 12px 4px 4px;
  border: 1px solid var(--travel-border);
  border-radius: 999px;
  background: #fff;
  cursor: pointer;
}

.user-name {
  font-size: 13px;
  color: #1d2129;
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.app-main {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
}

.app-footer {
  border-top: 1px solid var(--travel-border);
  background: #fff;
  padding: 18px 0;
}

.footer-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: var(--travel-sub);
  font-size: 12px;
  gap: 12px;
  flex-wrap: wrap;
}

.footer-meta {
  opacity: 0.8;
}

@media (max-width: 860px) {
  .nav-links {
    display: none;
  }

  .mobile-menu-btn {
    display: inline-flex;
  }

  .header-inner {
    height: 56px;
    gap: 8px;
  }

  .brand {
    min-width: 0;
    gap: 8px;
  }

  .brand-mark {
    width: 32px;
    height: 32px;
    border-radius: 9px;
    flex-shrink: 0;
  }

  .brand-text strong {
    font-size: 15px;
  }

  .brand-text small {
    display: none;
  }

  .header-actions {
    gap: 4px;
  }

  .user-name {
    display: none;
  }

  .user-chip {
    padding: 3px;
    border: none;
    background: transparent;
  }

  .app-footer {
    padding: 12px 0;
  }

  .footer-inner {
    flex-direction: column;
    align-items: flex-start;
    gap: 4px;
    line-height: 1.6;
  }
}

@media (max-width: 640px) {
  .app-footer {
    display: none;
  }
}

@media (max-width: 380px) {
  .header-actions :deep(.arco-btn-size-default) {
    padding: 0 10px;
  }

  .user-chip :deep(.arco-icon) {
    display: none;
  }
}
</style>
