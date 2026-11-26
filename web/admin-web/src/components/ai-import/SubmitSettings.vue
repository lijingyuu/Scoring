<template>
  <div class="submit-settings">
    <div class="ss-grid">
      <label>
        <span>裁判密码</span>
        <input
          data-review-path="settings.refereePassword"
          v-model.trim="settings.refereePassword"
          type="password"
          maxlength="16"
          placeholder="至少 8 位数字，可不填"
          autocomplete="new-password"
          @input="emitChange"
        />
        <em class="muted">选填，供裁判登录记分端使用</em>
      </label>
      <label>
        <span>赛务编排密码</span>
        <input
          data-review-path="settings.adminRefereePassword"
          v-model.trim="settings.adminRefereePassword"
          type="password"
          maxlength="16"
          placeholder="至少 8 位数字，可不填"
          autocomplete="new-password"
          @input="emitChange"
        />
        <em class="muted">选填；要先填裁判密码，且不能与裁判密码相同</em>
      </label>
    </div>

    <p class="muted ss-hint">两个密码都必须是至少 8 位数字，且不能相同；也可以都不填。提交时系统会再校验一次。</p>
  </div>
</template>

<script setup>
// 操作密码设置：只保留裁判密码与赛务编排密码两栏。
// 团体对阵形式已移到「赛事信息」面板（2026-11-26 布局调整）。
// settings 对象由父级持有并直接双向绑定，任何变更向上冒泡 change 以联动阻断计数。
const props = defineProps({
  settings: { type: Object, required: true },
})

const emit = defineEmits(['change'])

function emitChange() {
  emit('change')
}
</script>

<style scoped>
.ss-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 10px 16px;
}
.submit-settings label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 13px;
}
.submit-settings label > span {
  font-size: 12.5px;
}
.submit-settings em {
  font-style: normal;
  font-size: 12px;
}
.submit-settings input,
.submit-settings select {
  max-width: 260px;
}
.ss-hint {
  margin: 10px 0 0;
  font-size: 12px;
}
</style>
