<template>
  <AppShell :tabbar="activeTab" :padded="true" @change-tab="switchTab">
    <HallView v-show="activeTab === 'events'" ref="hallRef" />
    <MineView v-if="mineMounted" v-show="activeTab === 'me'" ref="mineRef" />
  </AppShell>
</template>

<script setup>
import AppShell from '@/components/layout/AppShell.vue'
import HallView from '@/views/hall/HallView.vue'
import MineView from '@/views/mine/MineView.vue'
import { useTabHostPage } from '@/composables/useTabHostPage'

const { activeTab, mineMounted, hallRef, mineRef, switchTab } = useTabHostPage('events')
</script>
