<template>
  <section class="panel submit-settings">
    <h2>提交设置（不进草稿，提交时注入）</h2>
    <div class="ss-grid">
      <label>
        <span>裁判密码 refereePassword</span>
        <input
          v-model.trim="settings.refereePassword"
          type="password"
          maxlength="16"
          placeholder="≥8 位数字，可选"
          autocomplete="new-password"
          @input="emitChange"
        />
        <em class="muted">选填；明文不落草稿库（草稿存 7 天且含未成年人姓名）</em>
      </label>
      <label>
        <span>赛务编排密码 adminRefereePassword</span>
        <input
          v-model.trim="settings.adminRefereePassword"
          type="password"
          maxlength="16"
          placeholder="≥8 位数字，可选"
          autocomplete="new-password"
          @input="emitChange"
        />
        <em class="muted">选填；须先设置裁判密码，且两密码不得相同</em>
      </label>

      <!-- 团体赛模板：仅羽毛球团体（sportType=0 ∧ participantType=1）显示（§8.4） -->
      <label v-if="isBadmintonTeam">
        <span>团体赛模板 teamMatchTemplate</span>
        <select v-model.number="settings.teamMatchTemplate" @change="onTemplateChange">
          <option :value="1">1 · 苏迪曼杯（默认）</option>
          <option :value="2">2 · 接力追分（不支持导入 → 转人工）</option>
          <option :value="3">3 · 自定义多项（需填 3/5/7 项）</option>
        </select>
        <em v-if="settings.teamMatchTemplate === 2" class="ss-warn">
          接力追分赛为预置 UNMAPPABLE（字段语义漂移），提交会被阻断，建议走人工建赛
        </em>
        <em v-else class="muted">排球恒为 0（无需选择）；个人赛不注入</em>
      </label>

      <!-- 排名模板：高级项，仅团体赛显示（§10.4：形态 A 恒忽略） -->
      <details v-if="isFormB" class="ss-advanced">
        <summary>高级：覆盖排名模板 rankingTemplate（仅特例使用）</summary>
        <label>
          <span>rankingTemplate</span>
          <select v-model="settings.rankingTemplate" @change="emitChange">
            <option v-for="opt in RANKING_TEMPLATES" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
          </select>
          <em class="muted">留空 ⇒ 后端按运动/模板兜底（排球 FIVB / 羽毛球团体 TEAM / 其余 BWF）</em>
        </label>
      </details>
    </div>

    <!-- 自定义多项（template=3）：项数 3/5/7，类型 S/D/MS/WS/MD/WD/XD -->
    <div v-if="isBadmintonTeam && settings.teamMatchTemplate === 3" class="ss-custom">
      <div class="ss-custom-head">
        <b>自定义多项子项</b>
        <label class="ss-count">
          项数
          <select :value="customCount" @change="resizeCustomItems">
            <option v-for="n in [3, 5, 7]" :key="n" :value="n">{{ n }} 项</option>
          </select>
        </label>
      </div>
      <div class="ss-custom-rows">
        <label v-for="(item, i) in settings.customItems" :key="i" class="ss-custom-row">
          <span>第 {{ i + 1 }} 项</span>
          <select v-model="item.itemType" @change="emitChange">
            <option v-for="t in CUSTOM_ITEM_TYPES" :key="t.value" :value="t.value">{{ t.label }}</option>
          </select>
        </label>
      </div>
      <em class="muted">displayOrder 按行序 1 起连续注入；类型与项数由后端复验</em>
    </div>

    <p class="muted ss-hint">密码仅允许数字且 ≥8 位；两密码相同或只填编排密码都会被拒绝提交。真实校验以服务端为准。</p>
  </section>
</template>

<script setup>
// 提交设置（Schema §8.4）：双密码、羽毛球团体三选一模板、高级排名模板。
// settings 对象由父级持有并直接双向绑定，任何变更向上冒泡 change 以联动阻断计数。
import { computed } from 'vue'
import { RANKING_TEMPLATES, CUSTOM_ITEM_TYPES } from '../../utils/aiImportDraft'

const props = defineProps({
  settings: { type: Object, required: true },
  sportType: { type: Number, default: null },
  participantType: { type: Number, default: null },
})

const emit = defineEmits(['change'])

const isBadmintonTeam = computed(() => props.sportType === 0 && props.participantType === 1)
const isFormB = computed(() => props.participantType === 1)

const customCount = computed(() => {
  const size = Array.isArray(props.settings.customItems) ? props.settings.customItems.length : 0
  return [3, 5, 7].includes(size) ? size : 3
})

function emitChange() {
  emit('change')
}

function onTemplateChange() {
  if (props.settings.teamMatchTemplate === 3) resizeCustomItems()
  emitChange()
}

function resizeCustomItems() {
  const target = customCount.value
  const items = Array.isArray(props.settings.customItems) ? props.settings.customItems : []
  const next = []
  for (let i = 0; i < target; i += 1) {
    const current = items[i]
    next.push({
      displayOrder: i + 1,
      itemType: current?.itemType || 'MS',
    })
  }
  props.settings.customItems = next
  emitChange()
}
</script>

<style scoped>
.submit-settings .ss-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: 10px 16px;
  margin-top: 10px;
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
.ss-warn {
  color: var(--warn-ink);
  background: var(--warn-bg);
  border: 1px solid var(--warn-gold);
  padding: 3px 8px;
}
.ss-advanced {
  font-size: 13px;
}
.ss-advanced summary {
  cursor: pointer;
  color: var(--accent);
}
.ss-custom {
  margin-top: 12px;
  border-top: 1px dashed var(--line);
  padding-top: 10px;
  display: grid;
  gap: 8px;
  font-size: 13px;
}
.ss-custom-head {
  display: flex;
  gap: 14px;
  align-items: center;
}
.ss-count {
  flex-direction: row !important;
  align-items: center;
  gap: 6px !important;
}
.ss-custom-rows {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
.ss-custom-row {
  flex-direction: row !important;
  align-items: center;
  gap: 6px !important;
}
.ss-hint {
  margin: 10px 0 0;
  font-size: 12px;
}
</style>
