<template>
  <AppShell :padded="true">
    <CreateHero
      ghost="01"
      eyebrow="BADMINTON / CREATE"
      title="羽毛球建赛"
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
              placeholder="例如：2026 秋季院系羽毛球赛"
              :maxlength="40"
              @update:model-value="state.form.name = $event"
            />
          </UiField>

          <UiField label="比赛地点" hint="可选">
            <UiInput
              :model-value="state.form.location"
              placeholder="例如：体育馆 1 号场"
              :maxlength="40"
              @update:model-value="state.form.location = $event"
            />
          </UiField>

          <view class="choice-label"><text>参赛形式 / ENTRY</text></view>
          <view class="choice-grid">
            <view
              class="choice-card"
              :class="{ 'is-active': isIndividual }"
              hover-class="choice-card--pressed"
              @tap="setParticipantType(0)"
            >
              <text class="choice-card__title">个人赛</text>
              <text class="choice-card__desc">单打 / 双打，可拆分多个组别</text>
            </view>
            <view
              class="choice-card"
              :class="{ 'is-active': !isIndividual }"
              hover-class="choice-card--pressed"
              @tap="setParticipantType(1)"
            >
              <text class="choice-card__title">团体赛</text>
              <text class="choice-card__desc">苏迪曼杯 / 接力 / 自定义多项</text>
            </view>
          </view>

          <template v-if="isIndividual">
            <view class="choice-label"><text>个人项目 / PROJECT</text></view>
            <view class="chip-row">
              <view
                class="chip"
                :class="{ 'is-active': !rosterDoubles }"
                hover-class="chip--pressed"
                @tap="setEntryType('singles')"
              >
                <text class="chip__label">单打</text>
              </view>
              <view
                class="chip"
                :class="{ 'is-active': rosterDoubles }"
                hover-class="chip--pressed"
                @tap="setEntryType('doubles')"
              >
                <text class="chip__label">双打</text>
              </view>
            </view>

            <view class="choice-label"><text>组别 / GROUPS</text></view>
            <view class="split-row">
              <text class="split-row__label">启用多组别，分别配置赛制与名单</text>
              <view
                class="chip"
                :class="{ 'is-active': divisionMode }"
                hover-class="chip--pressed"
                @tap="controller.actions.toggleDivisionsEnabled()"
              >
                <text class="chip__label">{{ divisionMode ? '已启用' : '未启用' }}</text>
              </view>
            </view>

            <template v-if="divisionMode">
              <view class="choice-label">
                <text>当前组别</text>
                <text class="text-link" @tap="addDivision">+ 添加组别</text>
              </view>
              <view class="division-rows">
                <view v-for="(row, rowIndex) in divisionRows" :key="'division-row-' + rowIndex" class="division-row">
                  <view
                    v-for="division in row"
                    :key="division.id"
                    class="division-tab"
                    :class="{ 'is-active': activeDivision?.id === division.id }"
                    @tap="controller.actions.selectDivision(division)"
                  >
                    {{ division.name || '未命名组别' }}
                  </view>
                </view>
              </view>

              <template v-if="activeDivision">
                <UiField label="组别名称">
                  <UiInput
                    :model-value="activeDivision.name"
                    placeholder="例如：男子单打"
                    :maxlength="20"
                    @update:model-value="activeDivision.name = $event"
                  />
                </UiField>
                <view class="split-row" style="margin-top: 10px">
                  <text class="split-row__label">项目</text>
                  <view class="chip-row">
                    <view
                      class="chip"
                      :class="{ 'is-active': activeDivision.entryType === 'singles' }"
                      @tap="controller.actions.setEntryType('singles')"
                    >
                      <text class="chip__label">单打</text>
                    </view>
                    <view
                      class="chip"
                      :class="{ 'is-active': activeDivision.entryType === 'doubles' }"
                      @tap="controller.actions.setEntryType('doubles')"
                    >
                      <text class="chip__label">双打</text>
                    </view>
                  </view>
                </view>
                <view
                  v-if="state.divisionDrafts.length > 2"
                  class="text-link"
                  style="margin-top: 10px"
                  @tap="removeDivision(activeDivision)"
                >
                  删除当前组别
                </view>
              </template>
            </template>
          </template>

          <template v-else>
            <view class="choice-label"><text>团体模板 / TEMPLATE</text></view>
            <view class="choice-grid choice-grid--three">
              <view
                class="choice-card"
                :class="{ 'is-active': state.form.teamMatchTemplate === 1 }"
                @tap="setTeamTemplate(1)"
              >
                <text class="choice-card__title">苏迪曼杯</text>
                <text class="choice-card__desc">男单 / 女单 / 男双 / 女双 / 混双</text>
              </view>
              <view
                class="choice-card"
                :class="{ 'is-active': state.form.teamMatchTemplate === 2 }"
                @tap="setTeamTemplate(2)"
              >
                <text class="choice-card__title">接力追分</text>
                <text class="choice-card__desc">人员流转，按分段累计得分</text>
              </view>
              <view
                class="choice-card"
                :class="{ 'is-active': state.form.teamMatchTemplate === 3 }"
                @tap="setTeamTemplate(3)"
              >
                <text class="choice-card__title">自定义多项</text>
                <text class="choice-card__desc">手动配置每个项目的类型</text>
              </view>
            </view>

            <view v-if="isRelayTemplate" class="split-row" style="margin-top: 12px">
              <text class="split-row__label">每队报名人数</text>
              <view class="stepper">
                <view class="stepper__btn" @tap="controller.actions.changeRelayMemberCount(-1)">−</view>
                <text class="stepper__value num">{{ state.form.relayMemberCount }}</text>
                <view class="stepper__btn" @tap="controller.actions.changeRelayMemberCount(1)">+</view>
              </view>
            </view>
          </template>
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

          <template v-if="divisionMode">
            <view class="division-rows">
              <view v-for="(row, rowIndex) in divisionRows" :key="'division-row-' + rowIndex" class="division-row">
                <view
                  v-for="division in row"
                  :key="division.id"
                  class="division-tab"
                  :class="{ 'is-active': activeDivision?.id === division.id }"
                  @tap="controller.actions.selectDivision(division)"
                >
                  {{ division.name || '未命名组别' }}
                </view>
              </view>
            </view>
          </template>

          <template v-if="formatState">
            <view class="choice-label"><text>赛制 / FORMAT</text></view>
            <view class="choice-grid choice-grid--three">
              <view
                v-for="option in tournamentOptions"
                :key="option.value"
                class="choice-card"
                :class="{ 'is-active': Number(formatState.tournamentType) === option.value }"
                @tap="setFormat(option.value)"
              >
                <text class="choice-card__title">{{ option.label }}</text>
                <text class="choice-card__desc">{{ option.desc }}</text>
              </view>
            </view>

            <template v-if="Number(formatState.tournamentType) === 0 || Number(formatState.tournamentType) === 1">
              <view class="choice-label"><text>淘汰名额</text></view>
              <view class="chip-row">
                <view
                  v-for="slot in [4, 8, 16, 32]"
                  :key="slot"
                  class="chip"
                  :class="{ 'is-active': Number(formatState.knockoutSlots) === slot }"
                  @tap="setSlots(slot)"
                >
                  <text class="chip__label">{{ slot }} 强</text>
                </view>
              </view>
            </template>

            <template v-if="Number(formatState.tournamentType) === 1">
              <view class="choice-label"><text>每组晋级</text></view>
              <view class="chip-row">
                <view
                  v-for="value in [1, 2]"
                  :key="value"
                  class="chip"
                  :class="{ 'is-active': Number(formatState.qualifiersPerGroup) === value }"
                  @tap="setQualifiers(value)"
                >
                  <text class="chip__label">{{ value }} 名</text>
                </view>
              </view>
            </template>

            <template v-if="Number(formatState.tournamentType) === 2">
              <view class="choice-label"><text>循环轮次</text></view>
              <view class="chip-row">
                <view
                  v-for="value in [1, 2]"
                  :key="value"
                  class="chip"
                  :class="{ 'is-active': Number(formatState.roundRobinRounds) === value }"
                  @tap="setRoundRobin(value)"
                >
                  <text class="chip__label">{{ value === 1 ? '单循环' : '双循环' }}</text>
                </view>
              </view>
            </template>

            <view
              v-if="Number(formatState.tournamentType) !== 2"
              class="split-row"
              style="margin-top: 12px"
            >
              <text class="split-row__label">季军赛</text>
              <view
                class="chip"
                :class="{ 'is-active': formatState.thirdPlaceEnabled }"
                @tap="toggleThirdPlace"
              >
                <text class="chip__label">{{ formatState.thirdPlaceEnabled ? '开启' : '关闭' }}</text>
              </view>
            </view>
          </template>
        </view>

        <view v-if="!isRelayTemplate" class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">RULES</text>
              <text class="form-section__title display">比分规则</text>
            </view>
          </view>

          <RuleEditor
            v-if="formatState && Number(formatState.tournamentType) !== 1"
            :rule="primaryRule"
            :title="Number(formatState.tournamentType) === 2 ? '循环赛规则' : '淘汰赛规则'"
          />
          <template v-if="formatState && Number(formatState.tournamentType) === 1">
            <RuleEditor :rule="groupRuleTarget" title="小组赛规则" />
            <RuleEditor :rule="knockoutRuleTarget" title="淘汰赛规则" />
          </template>
        </view>

        <view v-else class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">RULES</text>
              <text class="form-section__title display">接力规则</text>
            </view>
          </view>
        </view>

        <view v-if="isCustomTemplate" class="form-section">
          <view class="form-section__head">
            <view>
              <text class="eyebrow">CUSTOM / ITEMS</text>
              <text class="form-section__title display">自定义项目</text>
            </view>
            <text class="form-section__count num">{{ state.customItemCount }} 项</text>
          </view>

          <view class="split-row">
            <text class="split-row__label">项目数量</text>
            <view class="stepper">
              <view class="stepper__btn" @tap="changeCustomItemCount(-1)">−</view>
              <text class="stepper__value num">{{ state.customItemCount }}</text>
              <view class="stepper__btn" @tap="changeCustomItemCount(1)">+</view>
            </view>
          </view>

          <view
            v-for="(type, index) in state.customItemTypes"
            :key="index"
            class="custom-type-block"
          >
            <text class="split-row__label">第 {{ index + 1 }} 项</text>
            <view v-for="(row, rowIndex) in customTypeRows" :key="'type-' + index + '-' + rowIndex" class="chip-row">
              <view
                v-for="option in row"
                :key="option.value"
                class="chip"
                :class="{ 'is-active': type === option.value }"
                @tap="controller.actions.setCustomItemType(index, option.value)"
              >
                <text class="chip__label">{{ option.label }}</text>
              </view>
            </view>
          </view>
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
            v-for="option in badmintonRankingOptions"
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

      <!-- 03 名单 -->
      <template v-else-if="step === 3">
        <template v-if="isIndividual">
          <view class="form-section">
            <view class="form-section__head">
              <view>
                <text class="eyebrow">03 / ROSTER</text>
                <text class="form-section__title display">参赛名单</text>
              </view>
              <text class="form-section__count num">{{ activeRosterCount }} / {{ rosterDoubles ? '组' : '人' }}</text>
            </view>

            <view v-if="divisionMode" class="division-rows">
              <view v-for="(row, rowIndex) in divisionRows" :key="'division-row-' + rowIndex" class="division-row">
                <view
                  v-for="division in row"
                  :key="division.id"
                  class="division-tab"
                  :class="{ 'is-active': activeDivision?.id === division.id }"
                  @tap="controller.actions.selectDivision(division)"
                >
                  {{ division.name || '未命名组别' }}
                </view>
              </view>
            </view>

            <view class="roster-bar">
              <text>已录入 {{ activeRosterCount }} {{ rosterDoubles ? '组' : '人' }}</text>
              <text class="text-link" @tap="pasteOpen = !pasteOpen">{{ pasteOpen ? '收起批量录入' : '批量录入' }}</text>
            </view>

            <view v-for="(entry, index) in parsedRoster" :key="index" class="roster-row">
              <text class="roster-row__seed num">{{ pad2(index + 1) }}</text>
              <text class="roster-row__name">{{ entry.name }}</text>
              <text class="roster-row__tag">{{ rosterDoubles ? '双打' : '单打' }}</text>
              <view class="roster-row__remove" @tap="removeRosterEntry(index)">
                <UiIcon name="close" :size="13" />
              </view>
            </view>

            <view class="team-member team-member--new">
              <text class="team-member__seed num">＋</text>
              <UiInput v-model="newRosterName" class="team-member__name" placeholder="选手姓名" :maxlength="16" />
              <UiInput
                v-if="rosterDoubles"
                v-model="newRosterPartner"
                class="team-member__name"
                placeholder="搭档姓名"
                :maxlength="16"
              />
              <view class="team-member__add" hover-class="btn--pressed" @tap="addRosterEntry">
                <text>添加</text>
              </view>
            </view>

            <template v-if="pasteOpen">
              <textarea
                class="create-textarea"
                :value="pasteText"
                :placeholder="rosterDoubles ? '每行一组，两人用空格或 / 分隔' : '每行一名选手'"
                placeholder-class="input__placeholder"
                maxlength="2000"
                @input="pasteText = $event.detail.value"
              />
              <view class="btn btn--paper btn--sm" hover-class="btn--pressed" @tap="applyRosterPaste">
                <text class="btn__text">解析并替换名单</text>
              </view>
            </template>
          </view>
        </template>

        <template v-else>
          <view class="form-section">
            <view class="form-section__head">
              <view>
                <text class="eyebrow">03 / TEAMS</text>
                <text class="form-section__title display">参赛队伍</text>
              </view>
              <text class="form-section__count num">{{ state.form.teams.length }} 支</text>
            </view>

            <view class="roster-bar">
              <text>至少需要 2 支队伍</text>
              <text class="text-link" @tap="openTeamCreate">+ 添加队伍</text>
            </view>

            <TeamDraftEditor
              v-if="teamEditorOpen && state.teamDraft.editingIndex < 0"
              :draft="state.teamDraft"
              title="新增队伍"
              :min-members="teamMinMembers"
              :error="teamError"
              @save="saveTeam"
              @cancel="cancelTeam"
              @paste="pasteTeam"
            />

            <view v-if="!state.form.teams.length" class="division-empty">
              暂无队伍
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
                title="编辑队伍"
                :min-members="teamMinMembers"
                :error="teamError"
                @save="saveTeam"
                @cancel="cancelTeam"
                @paste="pasteTeam"
              />
            </template>
          </view>
        </template>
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
import UiIcon from '@/components/ui/UiIcon.vue'
import UiInput from '@/components/ui/UiInput.vue'
import {
  parsePlayerEntries,
  useCreateBadmintonController,
} from '@/features/create-badminton/controller'
import { getCriterionLabel } from '@/utils/ranking-options'
import {
  RELAY_RANKING_MODE,
  STANDARD_RANKING_MODE,
  TEAM_RANKING_MODE,
  defaultBaseTemplateForRankingMode,
  getRankingCriterionGroups,
} from '@/utils/ranking-options'
import { balancedRows } from '@/utils/balanced-rows'
import { MOCK_ENABLED } from '@/utils/demo'
import { mockCreateSuccess, seedMockBadminton } from '@/pkg-create/mock-create'
import { pad2 } from '@/utils/report-display'

const controller = useCreateBadmintonController()
const {
  state,
  isIndividual,
  isRelayTemplate,
  isCustomTemplate,
  divisionMode,
  activeDivision,
  rankingEnabled,
  badmintonRankingOptions,
} = controller

seedMockBadminton(state)

const steps = ['基础', '赛制', '名单', '裁判']
const step = ref(1)
const localError = ref('')
const pasteOpen = ref(false)
const pasteText = ref('')
const newRosterName = ref('')
const newRosterPartner = ref('')
const teamEditorOpen = ref(false)
const teamError = ref('')

const tournamentOptions = [
  { value: 0, label: '单败淘汰', desc: '一场定胜负，按签表推进' },
  { value: 1, label: '小组 + 淘汰', desc: '先循环，再进入淘汰' },
  { value: 2, label: '循环赛', desc: '按积分和排名规则决定名次' },
]

const rosterText = computed({
  get: () => {
    if (divisionMode.value) return activeDivision.value?.playersText || ''
    return state.form.players
  },
  set: (value) => {
    if (divisionMode.value && activeDivision.value) activeDivision.value.playersText = value
    else state.form.players = value
  },
})

const rosterDoubles = computed(() => (
  divisionMode.value
    ? activeDivision.value?.entryType === 'doubles'
    : state.form.entryType === 'doubles'
))

const parsedRoster = computed(() => (
  parsePlayerEntries(rosterText.value, rosterDoubles.value ? 2 : 1).entries
))

const rosterCount = computed(() => (
  divisionMode.value
    ? state.divisionDrafts.reduce(
      (sum, division) => sum + parsePlayerEntries(
        division.playersText,
        division.entryType === 'doubles' ? 2 : 1,
      ).entries.length,
      0,
    )
    : parsedRoster.value.length
))

const activeRosterCount = computed(() => parsedRoster.value.length)

const formatState = computed(() => (
  divisionMode.value ? activeDivision.value : state.form
))

const primaryRule = computed(() => {
  if (!formatState.value) return state.form.knockoutRule
  return Number(formatState.value.tournamentType) === 2
    ? (divisionMode.value ? formatState.value.rule : state.form.groupRule)
    : (divisionMode.value ? formatState.value.knockoutRule : state.form.knockoutRule)
})

const groupRuleTarget = computed(() => (
  divisionMode.value ? activeDivision.value?.rule : state.form.groupRule
))

const knockoutRuleTarget = computed(() => (
  divisionMode.value ? activeDivision.value?.knockoutRule : state.form.knockoutRule
))

const teamMinMembers = computed(() => (
  isRelayTemplate.value ? state.form.relayMemberCount : isCustomTemplate.value ? 3 : 2
))

const customRankingText = computed(() => (
  (state.form.rankingPriorities || []).map(getCriterionLabel).join(' / ')
))

const divisionRows = computed(() => balancedRows(state.divisionDrafts, 4))
const customTypeRows = computed(() => balancedRows(state.customItemOptions, 3))

const rankingMode = computed(() => {
  if (isIndividual.value) return STANDARD_RANKING_MODE
  if (isRelayTemplate.value) return RELAY_RANKING_MODE
  return TEAM_RANKING_MODE
})

const rankingGroups = computed(() => getRankingCriterionGroups(rankingMode.value))

const currentRankingName = computed(() => {
  if (!rankingEnabled.value) return '未启用'
  if (state.form.rankingTemplate === 'CUSTOM') {
    return customRankingText.value ? '自定义：' + customRankingText.value : '自定义'
  }
  const option = badmintonRankingOptions.value.find((item) => item.value === state.form.rankingTemplate)
  return option?.name || '默认模板'
})

const summaryItems = computed(() => {
  const items = [
    { label: '赛事', value: state.form.name || '未填写' },
    { label: '地点', value: state.form.location || '未填写' },
    {
      label: '形式',
      value: isIndividual.value
        ? '个人赛 · ' + (divisionMode.value ? '多组别' : rosterDoubles.value ? '双打' : '单打')
        : '团体赛 · ' + teamTemplateText(),
    },
  ]

  if (isIndividual.value) {
    if (divisionMode.value) {
      items.push({
        label: '组别',
        value: state.divisionDrafts
          .map((division) => `${division.name || '未命名'}（${division.entryType === 'doubles' ? '双打' : '单打'}）`)
          .join(' / ') || '未填写',
      })
    }
    items.push({ label: '名单', value: `${rosterCount.value} ${rosterDoubles.value ? '组' : '人'}` })
  } else {
    items.push({ label: '队伍', value: `${state.form.teams.length} 支` })
  }

  items.push({ label: '赛制', value: formatText() })
  items.push({ label: '排名', value: currentRankingName.value })
  items.push({
    label: '裁判密码',
    value: state.form.refereePassword ? '已设置' : '未设置',
  })
  return items
})

function formatText() {
  if (divisionMode.value) return '各组别单独配置'
  const option = tournamentOptions.find((item) => item.value === Number(state.form.tournamentType))
  return option?.label || '未选择'
}

function teamTemplateText() {
  if (state.form.teamMatchTemplate === 2) return '接力追分'
  if (state.form.teamMatchTemplate === 3) return '自定义多项'
  return '苏迪曼杯五项'
}

function setParticipantType(type) {
  controller.actions.setParticipantType(type)
  localError.value = ''
}

function setEntryType(type) {
  controller.actions.setEntryType(type)
}

function setTeamTemplate(template) {
  const result = controller.actions.setTeamMatchTemplate(template)
  if (result?.ok === false) localError.value = result.error
}

function setFormat(type) {
  if (divisionMode.value) controller.actions.setDivisionTournamentType(type)
  else controller.actions.setTournamentType(type)
}

function setSlots(value) {
  if (formatState.value) formatState.value.knockoutSlots = value
}

function setQualifiers(value) {
  if (divisionMode.value) controller.actions.setDivisionQualifiersPerGroup(value)
  else controller.actions.setQualifiersPerGroup(value)
}

function setRoundRobin(value) {
  if (formatState.value) formatState.value.roundRobinRounds = value
}

function toggleThirdPlace() {
  if (!formatState.value) return
  const next = !formatState.value.thirdPlaceEnabled
  if (divisionMode.value) controller.actions.setDivisionThirdPlaceEnabled(next)
  else controller.actions.setThirdPlaceEnabled(next)
}

function addDivision() {
  const result = controller.actions.addDivision()
  if (result?.ok === false) localError.value = result.error
}

function removeDivision(division) {
  if (!division) return
  const index = state.divisionDrafts.findIndex((item) => item.id === division.id)
  if (index < 0) return
  if (state.divisionDrafts.length <= 2) {
    localError.value = '多组别模式至少保留 2 个组别'
    return
  }
  uni.showModal({
    title: '删除组别',
    content: `确定要删除“${division.name || '未命名组别'}”吗？`,
    success: (result) => {
      if (result.confirm) controller.actions.applyRemoveDivision(index)
    },
  })
}

function changeCustomItemCount(delta) {
  const next = Math.max(1, Math.min(9, Number(state.customItemCount || 1) + delta))
  controller.actions.setCustomItemCount(next)
}

function selectRanking(option) {
  if (!option || option.disabled) return
  if (option.value === 'CUSTOM') {
    if (state.form.rankingTemplate !== 'CUSTOM') {
      state.form.rankingBaseTemplate = defaultBaseTemplateForRankingMode(rankingMode.value, 0)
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

function addRosterEntry() {
  localError.value = ''
  const name = newRosterName.value.trim()
  if (!name) {
    localError.value = '请先填写选手姓名'
    return
  }
  let line = name
  if (rosterDoubles.value) {
    const partner = newRosterPartner.value.trim()
    if (!partner) {
      localError.value = '双打需要填写搭档姓名'
      return
    }
    line = `${name} / ${partner}`
  }
  const current = rosterText.value.trim()
  rosterText.value = current ? `${current}\n${line}` : line
  newRosterName.value = ''
  newRosterPartner.value = ''
}

function removeRosterEntry(index) {
  const lines = rosterText.value.split(/\r?\n/).filter((line) => line.trim())
  lines.splice(index, 1)
  rosterText.value = lines.join('\n')
}

function applyRosterPaste() {
  localError.value = ''
  const parsed = parsePlayerEntries(pasteText.value, rosterDoubles.value ? 2 : 1)
  if (parsed.error) {
    localError.value = parsed.error
    return
  }
  if (!parsed.entries.length) {
    localError.value = '没有解析到有效名单'
    return
  }
  rosterText.value = parsed.entries.map((entry) => entry.name).join('\n')
  pasteText.value = ''
  pasteOpen.value = false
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
  teamError.value = result?.error || state.formError || '保存队伍失败'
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
    title: '删除队伍',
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
    if (step.value === 3) {
      if (isIndividual.value) {
        if (divisionMode.value) {
          for (const division of state.divisionDrafts) {
            const entries = parsePlayerEntries(
              division.playersText,
              division.entryType === 'doubles' ? 2 : 1,
            ).entries
            if (entries.length < 2) {
              localError.value = `${division.name || '未命名组别'} 至少需要 2 个参赛方`
              return
            }
          }
        } else if (rosterCount.value < 2) {
          localError.value = rosterDoubles.value ? '至少需要 2 组参赛组合' : '至少需要 2 名选手'
          return
        }
      } else if (state.form.teams.length < 2) {
        localError.value = '至少需要 2 支队伍'
        return
      }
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
