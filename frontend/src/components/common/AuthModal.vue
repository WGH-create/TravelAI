<template>
  <a-modal
    :visible="auth.loginOpen"
    :footer="false"
    :mask-closable="true"
    width="420px"
    @cancel="auth.closeLogin()"
  >
    <template #title>
      <div class="modal-title">
        <span class="logo">T</span>
        <div>
          <strong>欢迎来到 TravelAI</strong>
          <div class="modal-sub">登录后即可保存行程、与 Agent 对话</div>
        </div>
      </div>
    </template>

    <a-tabs v-model:active-key="mode" type="rounded" class="auth-tabs">
      <a-tab-pane key="login" title="登录">
        <a-form :model="loginForm" layout="vertical" @submit="submitLogin">
          <a-form-item field="username" label="用户名 / 邮箱">
            <a-input v-model="loginForm.username" placeholder="请输入用户名或邮箱" allow-clear>
              <template #prefix><icon-user /></template>
            </a-input>
          </a-form-item>
          <a-form-item field="password" label="密码">
            <a-input-password
              v-model="loginForm.password"
              placeholder="请输入密码"
              allow-clear
            />
          </a-form-item>
          <a-button
            type="primary"
            long
            html-type="submit"
            :loading="auth.loading"
            class="submit-btn"
          >
            登录
          </a-button>
          <div class="demo-tip">
            演示账号：<code>demo / demo123</code>
            <span>（首次启动运行 seed_data 后自动创建）</span>
          </div>
        </a-form>
      </a-tab-pane>

      <a-tab-pane key="register" title="注册">
        <a-form
          :model="registerForm"
          layout="vertical"
          @submit="submitRegister"
        >
          <a-form-item field="username" label="用户名">
            <a-input v-model="registerForm.username" placeholder="2-50 个字符" allow-clear>
              <template #prefix><icon-user /></template>
            </a-input>
          </a-form-item>
          <a-form-item field="email" label="邮箱">
            <a-input v-model="registerForm.email" placeholder="name@example.com" allow-clear>
              <template #prefix><icon-email /></template>
            </a-input>
          </a-form-item>
          <a-form-item field="password" label="密码">
            <a-input-password
              v-model="registerForm.password"
              placeholder="至少 6 位"
              allow-clear
            />
          </a-form-item>
          <a-button
            type="primary"
            long
            html-type="submit"
            :loading="auth.loading"
            class="submit-btn"
          >
            注册并登录
          </a-button>
        </a-form>
      </a-tab-pane>
    </a-tabs>
  </a-modal>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const mode = ref<'login' | 'register'>('login')
const loginForm = reactive({ username: '', password: '' })
const registerForm = reactive({ username: '', email: '', password: '' })

function afterLogin() {
  Message.success('登录成功')
  const redirect = route.query.redirect as string | undefined
  if (redirect) {
    router.push(redirect)
  } else if (route.path === '/') {
    router.push('/chat')
  }
}

async function submitLogin() {
  if (!loginForm.username || !loginForm.password) {
    Message.warning('请输入用户名和密码')
    return
  }
  try {
    await auth.login(loginForm.username, loginForm.password)
    afterLogin()
  } catch (error) {
    // 错误提示已在 axios 拦截器中统一处理
  }
}

async function submitRegister() {
  if (!registerForm.username || !registerForm.email || !registerForm.password) {
    Message.warning('请填写完整的注册信息')
    return
  }
  if (registerForm.password.length < 6) {
    Message.warning('密码至少 6 位')
    return
  }
  try {
    await auth.register(
      registerForm.username,
      registerForm.email,
      registerForm.password,
    )
    Message.success('注册成功')
    afterLogin()
  } catch (error) {
    // 错误提示已在 axios 拦截器中统一处理
  }
}
</script>

<style scoped>
.modal-title {
  display: flex;
  align-items: center;
  gap: 12px;
}

.logo {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  color: #fff;
  font-weight: 700;
  background: linear-gradient(135deg, #165dff, #14c9c9);
}

.modal-sub {
  font-size: 12px;
  color: var(--travel-sub);
  margin-top: 4px;
}

.auth-tabs {
  margin-top: 8px;
}

.submit-btn {
  margin-top: 8px;
}

.demo-tip {
  margin-top: 14px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f7f8fa;
  font-size: 12px;
  color: var(--travel-sub);
}

.demo-tip code {
  color: #165dff;
  font-weight: 600;
}
</style>
