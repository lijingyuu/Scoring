<template>
  <div v-if="items?.length" class="checks">
    <div v-for="item in items" :key="item.path" class="check">
      <span>
        <strong>{{ item.label }}</strong>
        · {{ item.dis ? '两次识别结果不同' : '请核对' }}
      </span>
      <template v-if="item.dis && item.canChoose">
        <button type="button" @click="$emit('choose', item, 'glm')">采用 {{ item.dis.glm ?? '空值' }}</button>
        <button type="button" @click="$emit('choose', item, 'ds')">采用 {{ item.dis.ds ?? '空值' }}</button>
      </template>
      <button v-else type="button" @click="$emit('choose', item, 'current')">
        确认当前值：{{ item.display }}
      </button>
    </div>
  </div>
</template>
<script setup>
defineProps({ items: Array })
defineEmits(['choose'])
</script>
<style scoped>
.checks,
.check {
  display: grid;
  gap: 6px;
}
.check {
  padding: 8px;
  border-inline-start: 3px solid var(--warn-gold);
  background: var(--panel);
  justify-items: start;
  font-size: 0.86rem;
}
.check button {
  color: var(--text);
  background: var(--panel-strong);
  border: 1px solid var(--line);
  border-radius: 6px;
  padding: 5px 9px;
  cursor: pointer;
}
</style>
