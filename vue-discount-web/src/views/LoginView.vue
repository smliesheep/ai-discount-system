<script setup lang="ts">
/**
 * 登录 / 注册页（同一页面切换，对应设计文档 5.2 的 LoginView 承载两个模式）。
 */
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { FormInstance, FormRules } from 'element-plus'
import { showAppToast } from '@/lib/dialog'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()


const mode = ref<'login' | 'register'>('login')
const submitting = ref(false)

const loginForm = reactive({
  username: '',
  password: '',
})

const registerForm = reactive({
  username: '',
  password: '',
  confirmPassword: '',
  nickname: '',
  phone: '',
})

const loginFormRef = ref<FormInstance>()
const registerFormRef = ref<FormInstance>()

const loginRules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

const registerRules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 3, max: 32, message: '长度需在 3-32 之间', trigger: 'blur' },
    { pattern: /^[A-Za-z0-9_]+$/, message: '只允许字母、数字与下划线', trigger: 'blur' },
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 64, message: '长度需在 6-64 之间', trigger: 'blur' },
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback: (error?: Error) => void) => {
        if (value !== registerForm.password) {
          callback(new Error('两次输入的密码不一致'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  nickname: [{ max: 32, message: '长度不能超过 32', trigger: 'blur' }],
  phone: [{ pattern: /^$|^\d{6,20}$/, message: '手机号格式不正确', trigger: 'blur' }],
}

const redirectTarget = computed(() => {
  const raw = route.query.redirect
  if (typeof raw === 'string' && raw.startsWith('/')) return raw
  return '/'
})

function switchMode(next: 'login' | 'register'): void {
  mode.value = next
}

async function handleLogin(): Promise<void> {
  const form = loginFormRef.value
  if (!form) return
  const valid = await form.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await userStore.login({ username: loginForm.username.trim(), password: loginForm.password })
    showAppToast(`欢迎回来，${userStore.displayName}`, 'success')
    // 登录后进入 AI 推荐页（系统不含购物车）
      await router.replace(redirectTarget.value)
  } catch {
    // 错误提示已由响应拦截器统一处理
  } finally {
    submitting.value = false
  }
}

async function handleRegister(): Promise<void> {
  const form = registerFormRef.value
  if (!form) return
  const valid = await form.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await userStore.register({
      username: registerForm.username.trim(),
      password: registerForm.password,
      nickname: registerForm.nickname.trim() || undefined,
      phone: registerForm.phone.trim() || undefined,
    })
    showAppToast('注册成功，正在为你自动登录', 'success')
    await userStore.login({
      username: registerForm.username.trim(),
      password: registerForm.password,
    })
    await router.replace(redirectTarget.value)
  } catch {
    // 拦截器已提示
  } finally {
    submitting.value = false
  }
}

function fillAdminDemo(): void {
  mode.value = 'login'
  loginForm.username = 'admin'
  loginForm.password = 'Admin@123'
  showAppToast('已填入管理员演示账号，点击登录即可', 'info')
}
</script>

<template>
  <div class="min-h-full flex items-center justify-center bg-gradient-to-br from-brand-50 to-gray-100 px-4 py-10">
    <div class="w-full max-w-4xl grid md:grid-cols-2 gap-0 app-card overflow-hidden">
      <!-- 左侧品牌区 -->
      <div class="hidden md:flex flex-col justify-between bg-brand-600 text-white p-8">
        <div>
          <div class="text-3xl mb-3">🛒</div>
          <h1 class="text-2xl font-semibold leading-9">AI 智能电商优惠系统</h1>
          <p class="mt-3 text-sm text-brand-100 leading-6">
            用自然语言描述需求，AI 助手会调用商品检索、优惠试算等工具，
            自动给出「叠加券后最便宜」的方案，并展示每一步计算过程。
          </p>
        </div>
        <ul class="mt-8 space-y-2 text-sm text-brand-100">
          <li>· 流式对话，工具调用过程实时可见</li>
          <li>· 优惠试算可解释，逐步展示计算过程</li>
          <li>· AI 推荐问答 + 后台管理（不含领券与下单）</li>
        </ul>
      </div>

      <!-- 右侧表单区 -->
      <div class="p-6 md:p-8 bg-white">
        <div class="flex gap-2 mb-6">
          <button
            type="button"
            class="px-4 py-2 rounded-md text-sm font-medium transition-colors"
            :class="mode === 'login' ? 'bg-brand-50 text-brand-700' : 'text-gray-500 hover:bg-gray-100'"
            @click="switchMode('login')"
          >
            登录
          </button>
          <button
            type="button"
            class="px-4 py-2 rounded-md text-sm font-medium transition-colors"
            :class="mode === 'register' ? 'bg-brand-50 text-brand-700' : 'text-gray-500 hover:bg-gray-100'"
            @click="switchMode('register')"
          >
            注册
          </button>
        </div>

        <!-- 登录表单 -->
        <el-form
          v-if="mode === 'login'"
          ref="loginFormRef"
          :model="loginForm"
          :rules="loginRules"
          label-position="top"
          @submit.prevent="handleLogin"
        >
          <el-form-item label="用户名" prop="username">
            <el-input v-model="loginForm.username" placeholder="请输入用户名" clearable />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input
              v-model="loginForm.password"
              type="password"
              placeholder="请输入密码"
              show-password
              @keyup.enter="handleLogin"
            />
          </el-form-item>
          <el-button
            type="primary"
            class="w-full"
            :loading="submitting"
            @click="handleLogin"
          >
            登录
          </el-button>
          <div class="mt-4 flex items-center justify-between text-xs text-gray-500">
            <span>还没有账号？</span>
            <el-button link type="primary" size="small" @click="switchMode('register')">
              立即注册
            </el-button>
          </div>
          <el-button link type="info" size="small" class="mt-2" @click="fillAdminDemo">
            填入管理员演示账号（admin / Admin@123）
          </el-button>
        </el-form>

        <!-- 注册表单 -->
        <el-form
          v-else
          ref="registerFormRef"
          :model="registerForm"
          :rules="registerRules"
          label-position="top"
          @submit.prevent="handleRegister"
        >
          <el-form-item label="用户名" prop="username">
            <el-input v-model="registerForm.username" placeholder="3-32 位字母、数字或下划线" clearable />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="registerForm.password" type="password" placeholder="6-64 位" show-password />
          </el-form-item>
          <el-form-item label="确认密码" prop="confirmPassword">
            <el-input
              v-model="registerForm.confirmPassword"
              type="password"
              placeholder="请再次输入密码"
              show-password
            />
          </el-form-item>
          <el-form-item label="昵称（可选）" prop="nickname">
            <el-input v-model="registerForm.nickname" placeholder="用于展示的名字" clearable />
          </el-form-item>
          <el-form-item label="手机号（可选）" prop="phone">
            <el-input v-model="registerForm.phone" placeholder="6-20 位数字" clearable />
          </el-form-item>
          <el-button type="primary" class="w-full" :loading="submitting" @click="handleRegister">
            注册并登录
          </el-button>
          <div class="mt-4 text-xs text-gray-500">
            已注册过？
            <el-button link type="primary" size="small" @click="switchMode('login')">返回登录</el-button>
          </div>
        </el-form>
      </div>
    </div>
  </div>
</template>
