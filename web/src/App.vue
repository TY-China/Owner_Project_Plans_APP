<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { clearToken } from './api'

const route = useRoute()
const router = useRouter()
const isLogin = computed(() => route.name === 'login')

function logout() {
  clearToken()
  router.replace({ name: 'login' })
}
</script>

<template>
  <div v-if="isLogin" class="login-shell">
    <router-view />
  </div>

  <el-container v-else class="app-shell" direction="vertical">
    <header class="app-header">
      <div class="brand">
        <span class="brand-mark">OP</span>
        <span>Owner Plans</span>
        <span class="brand-sub">管理端</span>
      </div>
      <div class="spacer" />
      <el-button text @click="router.push({ name: 'projects' })">项目列表</el-button>
      <el-button text type="danger" @click="logout">退出登录</el-button>
    </header>
    <el-main style="padding: 0">
      <router-view />
    </el-main>
  </el-container>
</template>
