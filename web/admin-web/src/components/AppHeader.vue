<template>
  <header class="app-header">
    <RouterLink class="brand-link" to="/lobby" aria-label="Eunomia 赛事大厅">
      <img src="/eunomia.svg" width="34" height="34" alt=""><strong>Eunomia</strong>
    </RouterLink>
    <RouterLink v-if="route.path === '/create'" class="back-home" to="/lobby">‹ 赛事大厅</RouterLink>
    <nav class="app-nav" aria-label="工作台">
      <RouterLink to="/lobby" :class="{ 'in-event': route.params.id }"><UiIcon name="court" />赛事大厅</RouterLink>
      <RouterLink to="/create"><UiIcon name="plus" />创建比赛</RouterLink>
    </nav>
    <div class="account-area">
      <ThemeSwitcher />
      <div ref="account" class="account" @keydown.esc="closeMenu">
        <button ref="toggle" type="button" class="account-toggle" :aria-expanded="open" :aria-label="nickname + '，账号菜单'" @click="open = !open">
          <span class="avatar">{{ Array.from(nickname)[0] }}</span>
          <span class="nickname">{{ nickname }}</span>
          <UiIcon name="down" :size="15" />
        </button>
        <div v-if="open" class="account-menu">
          <strong>{{ nickname }}</strong>
          <button type="button" @click="$emit('logout')"><UiIcon name="exit" />退出登录</button>
        </div>
      </div>
    </div>
  </header>
</template>

<script setup>
import { ref, onMounted, onUnmounted } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import ThemeSwitcher from './ThemeSwitcher.vue'
import UiIcon from './UiIcon.vue'

defineProps({ nickname: { type: String, default: '工作台用户' } })
defineEmits(['logout'])
const route = useRoute()
const open = ref(false)
const account = ref(null)
const toggle = ref(null)
function closeMenu() {
  open.value = false
  toggle.value?.focus()
}
function dismiss(event) {
  if (!account.value?.contains(event.target)) open.value = false
}
onMounted(() => {
  document.addEventListener('pointerdown', dismiss)
  document.addEventListener('focusin', dismiss)
})
onUnmounted(() => {
  document.removeEventListener('pointerdown', dismiss)
  document.removeEventListener('focusin', dismiss)
})
</script>

<style scoped>
.back-home { display:none; }
@media(max-width:599px) {
  .app-header .app-nav { display:none; }
  .app-header .brand-link strong { display:block; font-size:19px; }
  .app-header:has(.back-home) .brand-link strong { display:none; }
  .back-home { display:flex; align-items:center; min-height:44px; color:var(--accent); font-weight:600; }
  .account .account-toggle, .account-menu button { min-width:44px; min-height:44px; justify-content:center; }
}
.account { position: relative; border-left: 1px solid var(--line); padding-left: 16px; }
.account button {
  display: flex;
  align-items: center;
  gap: 9px;
  background: transparent;
  border: 0;
  color: var(--text);
  padding: 2px;
  font-size: 14px;
}
.account button:hover { color: var(--accent); }
.avatar {
  display: grid;
  place-items: center;
  font-size: 14px;
  font-weight: 700;
  border-radius: 50%;
  background: rgba(var(--accent-rgb), .12);
  color: var(--accent);
  width: 32px;
  height: 32px;
}
.nickname { max-width: 12em; text-overflow: ellipsis; white-space: nowrap; overflow: hidden; }
.account-menu {
  position: absolute;
  top: calc(100% + 10px);
  right: 0;
  width: 192px;
  padding: 8px;
  background: var(--panel-solid);
  border: 1px solid var(--line);
  border-radius: 12px;
  box-shadow: var(--popup-shadow);
}
.account-menu strong { display: block; padding: 8px; font-size: 14px; overflow-wrap: anywhere; }
.account-menu button { width: 100%; padding: 10px; border-top: 1px solid var(--line); }
@media (max-width: 760px) {
  .nickname, .account-toggle svg { display: none; }
  .account { padding-left: 8px; }
}
</style>
