<template>
  <AppShell :padded="true">
    <CreateHero
      ghost="02"
      eyebrow="VOLLEYBALL / CREATE"
      title="排球建赛"
      topbar-title="创建赛事"
      @back="goBack"
    />

    <view class="create-body">
      <CreateStepRail :steps="steps" :active="step" @select="goStep" />

      <text v-if="localError" class="create-error">{{ localError }}</text>

      <!-- 01 基础 -->
      <template v-if="step === 1">
        <view class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">01 / BASICS</text>
              <text class="form-section__title display">基础信息</text>
            </view>
            <text class="form-section__count num">STEP 1 / 4</text>
          </view>

          <UiField label="赛事名称">
            <UiInput
              :model-value="state.form.name"
              placeholder="例如：2026 院系排球联赛"
              :maxlength="40"
              @update:model-value="state.form.name = $event"
            />
          </UiField>

          <UiField label="比赛地点" hint="可选">
            <UiInput
              :model-value="state.form.location"
              placeholder="例如：体育馆 2 号场"
              :maxlength="40"
              @update:model-value="state.form.location = $event"
            />
          </UiField>
        </view>
      </template>

      <!-- 02 赛制 -->
      <template v-else-if="step === 2">
        <view class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">02 / FORMAT</text>
              <text class="form-section__title display">赛制与规则</text>
            </view>
            <text class="form-section__count num">STEP 2 / 4</text>
          </view>

          <view class="choice-label"><text>赛制 / FORMAT</text></view>
          <view class="choice-grid choice-grid--three">
            <view
              v-for="option in tournamentOptions"
              :key="option.value"
              class="choice-card"
              :class="{ 'is-active': Number(state.form.tournamentType) === option.value }"
              @tap="controller.actions.setTournamentType(option.value)"
            >
              <text class="choice-card__title">{{ option.label }}</text>
              <text class="choice-card__desc">{{ option.desc }}</text>
            </view>
          </view>

          <template v-if="Number(state.form.tournamentType) !== 2">
            <view class="choice-label"><text>淘汰名额</text></view>
            <view class="chip-row">
              <view
                v-for="slot in [4, 8, 16, 32]"
                :key="slot"
                class="chip"
                :class="{ 'is-active': Number(state.form.knockoutSlots) === slot }"
                @tap="controller.actions.setKnockoutSlots(slot)"
              >
                <text class="chip__label">{{ slot }} 强</text>
              </view>
            </view>
          </template>

          <template v-if="Number(state.form.tournamentType) === 1">
            <view class="choice-label"><text>每组晋级</text></view>
            <view class="chip-row">
              <view
                v-for="value in [1, 2]"
                :key="value"
                class="chip"
                :class="{ 'is-active': Number(state.form.qualifiersPerGroup) === value }"
                @tap="controller.actions.setQualifiersPerGroup(value)"
              >
                <text class="chip__label">{{ value }} 名</text>
              </view>
            </view>
          </template>

          <template v-if="Number(state.form.tournamentType) === 2">
            <view class="choice-label"><text>循环轮次</text></view>
            <view class="chip-row">
              <view
                v-for="value in [1, 2]"
                :key="value"
                class="chip"
                :class="{ 'is-active': Number(state.form.roundRobinRounds) === value }"
                @tap="state.form.roundRobinRounds = value"
              >
                <text class="chip__label">{{ value === 1 ? '单循环' : '双循环' }}</text>
              </view>
            </view>
          </template>

          <view v-if="Number(state.form.tournamentType) !== 2" class="split-row" style="margin-top: 12px">
            <text class="split-row__label">季军赛</text>
            <view
              class="chip"
              :class="{ 'is-active': state.form.thirdPlaceEnabled }"
              @tap="controller.actions.setThirdPlaceEnabled(!state.form.thirdPlaceEnabled)"
            >
              <text class="chip__label">{{ state.form.thirdPlaceEnabled ? '开启' : '关闭' }}</text>
            </view>
          </view>
        </view>

        <view class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">RULES</text>
              <text class="form-section__title display">局分规则</text>
            </view>
          </view>

          <template v-if="Number(state.form.tournamentType) === 1">
            <RuleEditor :rule="state.form.groupRule" title="小组赛规则" deciding :show-cap="false" />
            <RuleEditor :rule="state.form.knockoutRule" title="淘汰赛规则" deciding :show-cap="false" />
          </template>
          <RuleEditor
            v-else
            :rule="state.form"
            title="比赛规则"
            deciding
            :show-cap="false"
          />
        </view>

        <view v-if="rankingEnabled" class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">RANKING</text>
              <text class="form-section__title display">排名规则</text>
            </view>
            <text class="form-section__count num">PRIORITY</text>
          </view>

          <view
            v-for="option in volleyballRankingOptions"
            :key="option.value"
            class="template-row"
            :class="{ 'is-active': state.form.rankingTemplate === option.value, 'is-disabled': option.disabled }"
            @tap="selectRanking(option)"
          >
            <view class="template-row__radio" />
            <view class="template-row__body">
              <text class="template-row__name">{{ option.name }}</text>
              <text v-if="option.desc" class="template-row__desc">{{ option.desc }}</text>
            </view>
          </view>

          <RankingEditor
            v-if="state.form.rankingTemplate === 'CUSTOM'"
            :priorities="state.form.rankingPriorities"
            :groups="rankingGroups"
            @toggle="toggleRankingCriterion"
            @clear="state.form.rankingPriorities = []"
          />
        </view>
      </template>

      <!-- 03 球队 -->
      <template v-else-if="step === 3">
        <view class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">03 / TEAMS</text>
              <text class="form-section__title display">球队与队员</text>
            </view>
            <text class="form-section__count num">{{ teamCount }} 支</text>
          </view>

          <view class="roster-bar">
            <text>至少需要 2 支球队</text>
            <text class="text-link" @tap="openTeamCreate">+ 添加球队</text>
          </view>

          <TeamDraftEditor
            v-if="teamEditorOpen && state.teamDraft.editingIndex < 0"
            :draft="state.teamDraft"
            title="新增球队"
            :min-members="6"
            :show-jersey="true"
            :error="teamError"
            @save="saveTeam"
            @cancel="cancelTeam"
            @paste="pasteTeam"
          />

          <view v-if="!state.form.teams.length" class="division-empty">
            暂无球队
          </view>

          <template v-for="(team, index) in state.form.teams" :key="team.id || index">
            <view class="team-card" @tap="toggleTeamEdit(index)">
              <view class="team-card__head">
                <view>
                  <text class="team-card__name">{{ team.name }}</text>
                  <text class="team-card__meta">
                    {{ team.members.length }} 人 · 队长 {{ captainName(team) }}
                  </text>
                </view>
                <view class="team-card__actions" @tap.stop>
                  <view class="team-card__action" @tap="openTeamEdit(index)">编辑</view>
                  <view class="team-card__action team-card__action--danger" @tap="removeTeam(index)">删除</view>
                </view>
              </view>
            </view>
            <TeamDraftEditor
              v-if="teamEditorOpen && state.teamDraft.editingIndex === index"
              :draft="state.teamDraft"
              title="编辑球队"
              :min-members="6"
              :show-jersey="true"
              :error="teamError"
              @save="saveTeam"
              @cancel="cancelTeam"
              @paste="pasteTeam"
            />
          </template>
        </view>
      </template>

      <!-- 04 裁判 -->
      <template v-else>
        <view class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">04 / OFFICIALS</text>
              <text class="form-section__title display">裁判与权限</text>
            </view>
            <text class="form-section__count num">STEP 4 / 4</text>
          </view>

          <UiField label="现场执裁密码" hint="8–12 位数字">
            <UiInput
              :model-value="state.form.refereePassword"
              type="number"
              code
              placeholder="例如：08261530"
              :maxlength="12"
              @update:model-value="state.form.refereePassword = $event"
            />
          </UiField>

          <UiField label="赛务编排密码" hint="可选">
            <UiInput
              :model-value="state.form.adminRefereePassword"
              type="number"
              code
              placeholder="可选"
              :maxlength="12"
              @update:model-value="state.form.adminRefereePassword = $event"
            />
          </UiField>

          <view v-if="rankingEnabled" class="choice-label">
            <text>排名规则 / RANKING</text>
            <text class="text-link" @tap="goStep(2)">去赛制页调整</text>
          </view>
        </view>

        <CreateSummary :items="summaryItems" />
      </template>
    </view>

    <CreateDock
      :step="step"
      :total="4"
      :label="steps[step - 1]"
      :submitting="state.submitting"
      submit-label="创建赛事"
      @prev="prevStep"
      @next="nextStep"
    />
  </AppShell>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
import { onBackPress, onShow } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import CreateDock from '@/components/create/CreateDock.vue'
import CreateHero from '@/components/create/CreateHero.vue'
import CreateStepRail from '@/components/create/CreateStepRail.vue'
import CreateSummary from '@/components/create/CreateSummary.vue'
import RankingEditor from '@/components/create/RankingEditor.vue'
import RuleEditor from '@/components/create/RuleEditor.vue'
import TeamDraftEditor from '@/components/create/TeamDraftEditor.vue'
import UiField from '@/components/ui/UiField.vue'
import UiInput from '@/components/ui/UiInput.vue'
import { useCreateVolleyballController } from '@/features/create-volleyball/controller'
import { getCriterionLabel } from '@/utils/ranking-options'
import {
  STANDARD_RANKING_MODE,
  defaultBaseTemplateForRankingMode,
  getRankingCriterionGroups,
} from '@/utils/ranking-options'
import { MOCK_ENABLED } from '@/utils/demo'
import { mockCreateSuccess, seedMockVolleyball } from '@/pkg-create/mock-create'

const controller = useCreateVolleyballController()
const {
  state,
  teamCount,
  rankingEnabled,
  volleyballRankingOptions,
} = controller

seedMockVolleyball(state)

const steps = ['基础', '赛制', '球队', '裁判']
const step = ref(1)
const localError = ref('')
const teamEditorOpen = ref(false)
const teamError = ref('')

const tournamentOptions = [
  { value: 0, label: '单败淘汰', desc: '一场定胜负，按签表推进' },
  { value: 1, label: '小组 + 淘汰', desc: '先循环，再进入淘汰' },
  { value: 2, label: '循环赛', desc: '按积分和排名规则决定名次' },
]

const customRankingText = computed(() => (
  (state.form.rankingPriorities || []).map(getCriterionLabel).join(' / ')
))

const rankingGroups = computed(() => getRankingCriterionGroups(STANDARD_RANKING_MODE))

const currentRankingName = computed(() => {
  if (!rankingEnabled.value) return '未启用'
  if (state.form.rankingTemplate === 'CUSTOM') {
    return customRankingText.value ? '自定义：' + customRankingText.value : '自定义'
  }
  const option = volleyballRankingOptions.value.find((item) => item.value === state.form.rankingTemplate)
  return option?.name || '默认模板'
})

const summaryItems = computed(() => {
  const format = tournamentOptions.find((item) => item.value === Number(state.form.tournamentType))
  return [
    { label: '赛事', value: state.form.name || '未填写' },
    { label: '地点', value: state.form.location || '未填写' },
    { label: '赛制', value: format?.label || '未选择' },
    { label: '球队', value: `${state.form.teams.length} 支` },
    { label: '排名', value: currentRankingName.value },
    { label: '裁判密码', value: state.form.refereePassword ? '已设置' : '未设置' },
  ]
})

function selectRanking(option) {
  if (!option || option.disabled) return
  if (option.value === 'CUSTOM') {
    if (state.form.rankingTemplate !== 'CUSTOM') {
      state.form.rankingBaseTemplate = defaultBaseTemplateForRankingMode(STANDARD_RANKING_MODE, 1)
    }
    state.form.rankingTemplate = 'CUSTOM'
    return
  }
  const result = controller.actions.selectRankingTemplate(option)
  if (result?.ok === false) localError.value = result.error
}

function toggleRankingCriterion(value) {
  if (!value) return
  const current = Array.isArray(state.form.rankingPriorities) ? state.form.rankingPriorities : []
  state.form.rankingPriorities = current.includes(value)
    ? current.filter((item) => item !== value)
    : [...current, value]
}

function openTeamCreate() {
  teamError.value = ''
  controller.actions.beginCreateTeam()
  teamEditorOpen.value = true
  nextTick(() => {
    uni.pageScrollTo({ selector: '#team-editor', duration: 220 })
  })
}

function openTeamEdit(index) {
  teamError.value = ''
  controller.actions.beginEditTeam(index)
  teamEditorOpen.value = true
  nextTick(() => {
    uni.pageScrollTo({ selector: '#team-editor', duration: 220 })
  })
}

function toggleTeamEdit(index) {
  if (teamEditorOpen.value && state.teamDraft.editingIndex === index) {
    cancelTeam()
    return
  }
  openTeamEdit(index)
}

function cancelTeam() {
  controller.actions.cancelTeamEdit()
  teamEditorOpen.value = false
  teamError.value = ''
}

function saveTeam() {
  teamError.value = ''
  const result = controller.actions.saveTeam()
  if (result?.ok) {
    teamEditorOpen.value = false
    return
  }
  teamError.value = result?.error || state.formError || '保存球队失败'
}

function pasteTeam() {
  teamError.value = ''
  const result = controller.actions.applyQuickPaste()
  if (result?.ok === false) teamError.value = result.error || state.formError || '解析名单失败'
}

function removeTeam(index) {
  const team = state.form.teams[index]
  if (!team) return
  uni.showModal({
    title: '删除球队',
    content: `确定要删除“${team.name}”吗？`,
    success: (result) => {
      if (result.confirm) controller.actions.removeTeam(index)
    },
  })
}

function captainName(team) {
  const captain = (team.members || []).find((member) => member.captain)
  return captain?.name || '未指定'
}

function goStep(target) {
  localError.value = ''
  step.value = target
}

function prevStep() {
  localError.value = ''
  step.value = Math.max(1, step.value - 1)
}

function nextStep() {
  localError.value = ''
  if (!MOCK_ENABLED) {
    if (step.value === 1 && !state.form.name.trim()) {
      localError.value = '请输入赛事名称'
      return
    }
    if (step.value === 3 && state.form.teams.length < 2) {
      localError.value = '至少需要 2 支球队'
      return
    }
  }
  if (step.value >= 4) {
    submit()
    return
  }
  step.value += 1
}

async function submit() {
  if (state.submitting) return
  localError.value = ''
  if (MOCK_ENABLED) {
    mockCreateSuccess()
    return
  }
  const result = await controller.actions.createTournament()
  if (result?.ok === false) {
    const message = result.error || state.formError || '创建失败，请检查填写内容'
    localError.value = message
    uni.showToast({ title: message, icon: 'none' })
  }
}

function goBack() {
  controller.actions.goBack()
}

onShow(() => {
  if (MOCK_ENABLED) {
    controller.actions.consumeCustomRankingResult()
    return
  }
  controller.onShow()
})

onBackPress(() => {
  controller.actions.goBack()
  return true
})
</script>
