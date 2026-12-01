<template>
  <AppShell :padded="true">
    <view class="dev-hero">
      <view class="dev-hero__grid" />
      <view class="dev-hero__top">
        <AppTopbar tone="onBlock" :brand-small="'KIT'">
          <template #right>
            <view class="dev-hero__tag">P0</view>
          </template>
        </AppTopbar>
      </view>

      <view class="dev-hero__body">
        <text class="eyebrow eyebrow--ink">DESIGN SYSTEM / 2026</text>
        <text class="dev-hero__title display">SIDELINE</text>
        <text class="dev-hero__title dev-hero__title--cn display">组件验收</text>
        <text class="dev-hero__lead">
          零圆角、切角、硬投影、球场网格。P0 只交付设计底座，
          下面每个零件都会在 P1–P9 的页面里复用。
        </text>
        <view class="dev-hero__meta">
          <view class="dev-hero__meta-item">
            <text class="dev-hero__meta-num num">{{ accents.length }}</text>
            <text class="dev-hero__meta-label">强调色</text>
          </view>
          <view class="dev-hero__meta-item">
            <text class="dev-hero__meta-num num">02</text>
            <text class="dev-hero__meta-label">明暗模式</text>
          </view>
          <view class="dev-hero__meta-item">
            <text class="dev-hero__meta-num num">{{ iconNames.length }}</text>
            <text class="dev-hero__meta-label">图标</text>
          </view>
        </view>
      </view>

      <view class="dev-hero__accent">
        <view v-for="item in accents" :key="item.id" class="dev-hero__accent-bar" :style="{ background: item.color }" />
      </view>
    </view>

    <view class="dev-body">
      <view class="dev-note">
        <text class="dev-note__tag">验收提示</text>
        <text class="dev-note__text">
          右上角外观按钮可切换三套强调色与明暗模式；下面的按钮、弹层、Toast、状态块都可以直接点。
        </text>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">01 / BUTTONS</text>
            <text class="dev-section__title display">按钮</text>
          </view>
          <text class="dev-section__note">VARIANT / SIZE / STATE</text>
        </view>
        <view class="dev-panel">
          <view class="dev-stack">
            <UiButton variant="accent" icon-right="arrowRight" @tap="notify('主按钮：创建赛事')">创建赛事</UiButton>
            <UiButton variant="ink" icon-right="arrowRight" @tap="notify('次按钮：进入赛程')">进入赛程</UiButton>
            <UiButton variant="sand" @tap="notify('第三层级：参赛名单')">参赛名单</UiButton>
            <UiButton variant="ghost" @tap="notify('幽灵按钮：临场规则')">临场规则</UiButton>
            <UiButton variant="danger" icon="alert" @tap="notify('危险操作')">确认退赛</UiButton>
          </view>
          <view class="dev-row dev-row--wrap">
            <UiButton variant="accent" size="sm">小号</UiButton>
            <UiButton variant="paper" size="sm">纸白</UiButton>
            <UiButton variant="ink" size="sm" :loading="true">加载中</UiButton>
            <UiButton variant="ink" size="sm" :disabled="true">禁用</UiButton>
          </view>
          <UiButton variant="accent" block icon-right="arrowRight">整行按钮 / BLOCK</UiButton>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">02 / CHIPS &amp; STATUS</text>
            <text class="dev-section__title display">标签与状态</text>
          </view>
          <text class="dev-section__note">SCANNABLE AT DISTANCE</text>
        </view>
        <view class="dev-panel">
          <view class="dev-chip-row">
            <UiChip
              v-for="item in chips"
              :key="item.id"
              :active="activeChip === item.id"
              :tone="item.tone || 'default'"
              @tap="activeChip = item.id"
            >
              {{ item.label }}
            </UiChip>
          </view>
          <view class="dev-row dev-row--wrap">
            <UiStatus tone="live" label="进行中" />
            <UiStatus tone="soon" label="即将开始" />
            <UiStatus tone="ended" label="已结束" />
            <UiStatus tone="archive" label="已归档" />
          </view>
          <view class="dev-row dev-row--wrap">
            <UiTag>羽毛球</UiTag>
            <UiTag tone="ink">排球</UiTag>
            <UiTag tone="sand">小组赛</UiTag>
            <UiTag tone="alert">关键分</UiTag>
          </view>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">03 / CARDS</text>
            <text class="dev-section__title display">卡片</text>
          </view>
          <text class="dev-section__note">CUT / SHADOW / TONE</text>
        </view>
        <view class="dev-stack">
          <UiCard shadow="card">
            <view class="dev-card">
              <view class="dev-card__head">
                <UiTag tone="sand">羽毛球</UiTag>
                <UiStatus tone="live" label="进行中" />
              </view>
              <text class="dev-card__title display">2026 秋季院系羽毛球赛</text>
              <text class="dev-card__meta">体育馆 1 号场 · 小组 + 淘汰 · BO3 · 21 分</text>
              <view class="dev-card__foot">
                <text class="dev-card__code num">01</text>
                <text class="dev-card__meta">3 个组别 · 12 人关注</text>
              </view>
            </view>
          </UiCard>

          <UiCard tone="ink" shadow="ink">
            <view class="dev-card dev-card--ink">
              <view class="dev-card__head">
                <UiTag tone="paper">排球</UiTag>
                <UiStatus tone="archive" label="已归档" />
              </view>
              <text class="dev-card__title display">深色卡片 / 记分台</text>
              <text class="dev-card__meta">黑底、纸白字、强调色信号点</text>
            </view>
          </UiCard>

          <UiCard tone="accent" shadow="accent">
            <view class="dev-card dev-card--accent">
              <view class="dev-card__head">
                <UiTag tone="ink">VOLT</UiTag>
                <UiStamp tone="ink" :rotate="false">主卡</UiStamp>
              </view>
              <text class="dev-card__title display">强调色卡片</text>
              <text class="dev-card__meta">用于主行动、关键分与当前局</text>
            </view>
          </UiCard>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">04 / METRICS</text>
            <text class="dev-section__title display">指标与进度</text>
          </view>
          <text class="dev-section__note">TABULAR NUMBERS</text>
        </view>
        <view class="dev-stack">
          <UiMetrics :items="metricsInk" />
          <UiMetrics :items="metricsAccent" tone="accent" />
          <UiMetrics :items="metricsPaper" tone="paper" />
          <view class="dev-panel">
            <view class="progress-label">
              <text>赛程进度</text>
              <text class="progress-label__value">05 / 08</text>
            </view>
            <UiSegments :total="8" :active="5" />
            <view class="dev-gap" />
            <UiSegments :total="3" :active="[0, 1]" tone="ink" />
          </view>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">05 / FORM</text>
            <text class="dev-section__title display">搜索与表单</text>
          </view>
          <text class="dev-section__note">INPUT / FIELD / CODE</text>
        </view>
        <view class="dev-panel dev-stack">
          <UiSearch v-model="keyword" @search="notify('搜索：' + (keyword || '空'))" />
          <UiField label="赛事名称 / EVENT NAME" hint="建议包含年份、院系和项目。">
            <UiInput v-model="form.name" placeholder="2026 秋季院系羽毛球赛" />
          </UiField>
          <UiField label="现场执裁密码 / 8 DIGITS" hint="裁判输入密码后获得本机执裁权。">
            <UiInput v-model="form.code" :code="true" :maxlength="8" placeholder="08261530" />
          </UiField>
          <UiField label="错误示例" error="密码必须不少于 8 位数字">
            <UiInput v-model="form.bad" placeholder="123" />
          </UiField>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">06 / IDENTITY</text>
            <text class="dev-section__title display">头像 / 印章 / 图标</text>
          </view>
          <text class="dev-section__note">DATA URI ICONS</text>
        </view>
        <view class="dev-panel">
          <view class="dev-row">
            <UiAvatar text="张" />
            <UiAvatar text="创" tone="ink" />
            <UiAvatar text="排" tone="sand" />
            <UiAvatar text="裁" tone="paper" />
          </view>
          <view class="dev-row dev-row--wrap">
            <UiStamp>已签</UiStamp>
            <UiStamp tone="ink" :rotate="false">已封存</UiStamp>
            <UiStamp tone="muted" :rotate="false">草稿</UiStamp>
            <UiStamp tone="alert">退赛</UiStamp>
          </view>
          <view class="dev-icon-grid">
            <view v-for="name in iconNames" :key="name" class="dev-icon-cell">
              <UiIcon :name="name" :size="22" tone="ink" />
              <text class="dev-icon-cell__label">{{ name }}</text>
            </view>
          </view>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">07 / SCORE</text>
            <text class="dev-section__title display">比分</text>
          </view>
          <text class="dev-section__note">BARLOW CONDENSED</text>
        </view>
        <view class="dev-score">
          <view class="dev-score__team">
            <text class="dev-score__serve">发球</text>
            <text class="dev-score__name display">张伟</text>
            <text class="dev-score__en num">ZHANG WEI · 种子 1</text>
          </view>
          <view class="dev-score__main">
            <view class="score-display">
              <text>21</text>
              <text class="score-display__sep">:</text>
              <text>18</text>
            </view>
            <text class="dev-score__game num">第 2 局 / GAME 2 · BO3</text>
          </view>
          <view class="dev-score__team dev-score__team--right">
            <text class="dev-score__name display">李娜</text>
            <text class="dev-score__en num">LI NA · 种子 4</text>
          </view>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">08 / STATES</text>
            <text class="dev-section__title display">全局状态</text>
          </view>
          <text class="dev-section__note">LOADING / EMPTY / ERROR</text>
        </view>
        <view class="dev-stack">
          <UiStateBlock tag="LOADING" title="加载中" note="数据未返回时用骨架占位，保留列表节奏。">
            <UiSkeleton :lines="3" />
          </UiStateBlock>
          <UiStateBlock tag="EMPTY" title="空状态" note="空状态要给出唯一下一步。">
            <UiEmpty title="还没有赛事" description="创建第一场比赛，或者从邀请链接进入。" action-text="创建赛事" @action="notify('空状态行动')" />
          </UiStateBlock>
          <UiStateBlock tag="NO RESULT" tag-tone="sand" title="搜索无结果" note="保留搜索词，方便直接修改。">
            <UiEmpty num="" title="没有匹配的赛事" description="换个关键词，或清空筛选条件。" action-text="清空筛选" :ghost="true" @action="notify('清空筛选')" />
          </UiStateBlock>
          <UiStateBlock tag="ERROR" tag-tone="alert" title="加载失败" note="失败态用橙色，重试按钮必须显眼。">
            <UiError code="503" title="赛事数据没有拿到" description="网络恢复了，但服务暂时不可用。" @action="notify('重新加载')" />
          </UiStateBlock>
          <UiStateBlock tag="OFFLINE" tag-tone="alert" title="离线 / 网络不稳定" note="斜纹横幅是唯一允许的警告边框。">
            <UiOffline />
          </UiStateBlock>
          <UiStateBlock tag="PENDING" title="待同步" note="不要阻止裁判继续记分。">
            <view class="state-demo state-demo--pending">
              <UiStatus tone="live" label="待同步" />
              <text class="state-demo__title">3 条记分记录排队中</text>
              <UiSegments :total="4" :active="2" />
            </view>
          </UiStateBlock>
          <UiStateBlock tag="READONLY" tag-tone="ink" title="只读 / 已归档" note="用印章和降低饱和度表达，不隐藏按钮。">
            <view class="state-demo state-demo--readonly">
              <UiStamp tone="ink" :rotate="false">已归档</UiStamp>
              <text class="state-demo__title">2026 春季羽毛球邀请赛</text>
              <text class="state-demo__desc">比分、名单和战报均已锁定。</text>
            </view>
          </UiStateBlock>
          <UiStateBlock tag="EXECUTION LOCK" tag-tone="alert" title="执裁权被占用" :dark="true" note="横屏记分板必须全屏覆盖。">
            <view class="state-demo state-demo--lock">
              <view class="state-hazard" />
              <view class="state-lock">!</view>
              <text class="state-demo__title">另一台设备正在执裁</text>
              <text class="state-demo__desc">当前设备只能查看，不能继续操作。</text>
              <view class="state-inline-btn state-inline-btn--accent" @tap="notify('重新接管')">
                <text>重新接管</text>
              </view>
            </view>
          </UiStateBlock>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">09 / OVERLAYS</text>
            <text class="dev-section__title display">弹层与反馈</text>
          </view>
          <text class="dev-section__note">MODAL / TOAST / SHEET</text>
        </view>
        <view class="dev-panel dev-stack">
          <view class="dev-row dev-row--wrap">
            <UiButton variant="accent" size="sm" @tap="modalVisible = true">打开确认弹窗</UiButton>
            <UiButton variant="paper" size="sm" @tap="notify('轻提示：比分已同步 · 3 条记录')">显示 Toast</UiButton>
            <UiButton variant="ink" size="sm" icon="theme" @tap="openThemeSheet">打开外观面板</UiButton>
          </view>
          <view class="dev-modal-sample">
            <view class="state-modal">
              <view class="state-modal__head">
                <text class="state-modal__eyebrow">DANGER / LOCK</text>
                <text class="state-modal__title">归档这场比赛？</text>
              </view>
              <view class="state-modal__body">
                <text class="state-demo__desc">归档后比分、名单与战报将锁定。</text>
                <view class="state-modal__actions">
                  <text class="state-modal__action">取消</text>
                  <text class="state-modal__action is-accent">确认归档</text>
                </view>
              </view>
            </view>
          </view>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">10 / NAVIGATION</text>
            <text class="dev-section__title display">导航</text>
          </view>
          <text class="dev-section__note">TABBAR / DOCK</text>
        </view>
        <view class="dev-panel">
          <AppTabbar active="events" :is-static="true" :preview="true" />
          <view class="dev-gap" />
          <AppDock :is-static="true">
            <template #meta>
              <text>当前身份 / <text class="dock-meta__strong">创建者</text></text>
              <text>3 组别 · 32 人</text>
            </template>
            <UiButton variant="accent" icon-right="arrowRight">进入赛程</UiButton>
            <UiButton variant="paper">名单</UiButton>
          </AppDock>
        </view>
      </view>

      <view class="dev-section">
        <view class="dev-section__head">
          <view>
            <text class="eyebrow">11 / TYPE</text>
            <text class="dev-section__title display">字体</text>
          </view>
          <text class="dev-section__note">SMILEY SANS / BARLOW</text>
        </view>
        <view class="dev-type">
          <text class="dev-type__display display">赛场正在发生</text>
          <text class="dev-type__display-cn display">赛事大厅 · 创建赛事 · 赛后战报</text>
          <text class="dev-type__num num">21 : 18 · 2026 · BO3</text>
          <text class="dev-type__body">正文回到系统黑体，保证长文本与动态赛事名可读。</text>
          <text class="dev-type__label num">BARLOW CONDENSED · ITALIC · TABULAR NUMS</text>
        </view>
      </view>

      <view class="dev-foot">
        <text class="dev-foot__mark num">P0 / DESIGN SYSTEM</text>
        <text class="dev-foot__text">下一步 P1：赛事大厅、我的、赛事详情。</text>
      </view>
    </view>

    <UiModal
      :visible="modalVisible"
      eyebrow="DANGER / LOCK"
      title="归档这场比赛？"
      @close="modalVisible = false"
    >
      <text class="dev-modal-text">
        归档后整场赛事进入只读状态：比分不能再改，名单与战报也会锁定。
      </text>
      <UiMetrics :items="modalMetrics" class="dev-modal-metrics" />
      <template #foot>
        <UiButton variant="sand" @tap="modalVisible = false">取消</UiButton>
        <UiButton variant="accent" @tap="confirmModal">确认归档</UiButton>
      </template>
    </UiModal>
  </AppShell>
</template>

<script setup>
import { ref, reactive } from 'vue'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import AppTabbar from '@/components/layout/AppTabbar.vue'
import AppDock from '@/components/layout/AppDock.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiChip from '@/components/ui/UiChip.vue'
import UiTag from '@/components/ui/UiTag.vue'
import UiStatus from '@/components/ui/UiStatus.vue'
import UiCard from '@/components/ui/UiCard.vue'
import UiSearch from '@/components/ui/UiSearch.vue'
import UiField from '@/components/ui/UiField.vue'
import UiInput from '@/components/ui/UiInput.vue'
import UiMetrics from '@/components/ui/UiMetrics.vue'
import UiSegments from '@/components/ui/UiSegments.vue'
import UiAvatar from '@/components/ui/UiAvatar.vue'
import UiStamp from '@/components/ui/UiStamp.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiOffline from '@/components/ui/UiOffline.vue'
import UiStateBlock from '@/components/ui/UiStateBlock.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useTheme } from '@/store/theme'

const { accents, openThemeSheet } = useTheme()

const keyword = ref('')
const form = reactive({ name: '', code: '', bad: '' })
const activeChip = ref('all')
const modalVisible = ref(false)

const chips = [
  { id: 'all', label: '全部' },
  { id: 'badminton', label: '羽毛球' },
  { id: 'volleyball', label: '排球' },
  { id: 'fav', label: '☆ 收藏', tone: 'fav' },
  { id: 'live', label: '进行中', tone: 'live' },
]

const metricsInk = [
  { value: '03', label: '组别 / GROUPS' },
  { value: '32', label: '选手 / PLAYERS' },
  { value: '06', label: '今日场次 / TODAY' },
]

const metricsAccent = [
  { value: '21', unit: '分', label: '每局 / POINTS' },
  { value: '03', unit: '局', label: '局数 / BEST OF' },
  { value: '08', unit: '队', label: '参赛 / TEAMS' },
]

const metricsPaper = [
  { value: '12', label: '收藏 / SAVED' },
  { value: '03', label: '创建 / CREATED' },
  { value: '08', label: '归档 / ARCHIVED' },
]

const modalMetrics = [
  { value: '03', label: '组别' },
  { value: '32', label: '选手' },
  { value: '14', label: '场次' },
]

const iconNames = [
  'back', 'forward', 'share', 'star', 'starFill', 'search', 'plus', 'minus',
  'close', 'check', 'arrowRight', 'arrowLeft', 'theme', 'settings', 'edit', 'more',
  'undo', 'pause', 'play', 'sound', 'clock', 'trophy', 'lock', 'alert',
  'refresh', 'user', 'users', 'filter', 'calendar', 'location', 'team', 'score',
]

function notify(text) {
  showUiToast(text)
}

function confirmModal() {
  modalVisible.value = false
  notify('已提交归档（验收样张）')
}
</script>

<style scoped>
.dev-hero {
  position: relative;
  overflow: hidden;
  padding: calc(var(--status-bar-height) + 14px) 20px 0;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, 100% 0, 100% calc(100% - 28px), 0 100%);
}

.dev-hero__grid {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background-image:
    linear-gradient(to right, rgba(247, 247, 239, 0.05) 1px, transparent 1px),
    linear-gradient(to bottom, rgba(247, 247, 239, 0.05) 1px, transparent 1px);
  background-size: 84px 84px;
  pointer-events: none;
}

.dev-hero__top,
.dev-hero__body,
.dev-hero__accent {
  position: relative;
  z-index: 1;
}

.dev-hero__tag {
  display: inline-flex;
  min-height: 26px;
  align-items: center;
  padding: 0 9px;
  background: var(--accent);
  color: var(--accent-ink);
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 700;
  font-size: 11px;
  letter-spacing: 0.16em;
}

.dev-hero__body {
  padding: 26px 0 24px;
}

.dev-hero__title {
  display: block;
  margin-top: 10px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 700;
  font-size: 58px;
  line-height: 0.82;
  letter-spacing: -0.02em;
  color: var(--on-block);
}

.dev-hero__title--cn {
  margin-top: 6px;
  font-family: var(--font-display);
  font-style: normal;
  font-size: 34px;
  letter-spacing: -0.03em;
  color: var(--accent);
}

.dev-hero__lead {
  display: block;
  max-width: 330px;
  margin-top: 16px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--on-block-muted);
}

.dev-hero__meta {
  display: flex;
  gap: 10px;
  margin-top: 22px;
}

.dev-hero__meta-item {
  flex: 1;
  padding: 10px 10px 9px;
  background: rgba(247, 247, 239, 0.08);
}

.dev-hero__meta-num {
  display: block;
  font-size: 30px;
  color: var(--accent);
}

.dev-hero__meta-label {
  display: block;
  margin-top: 4px;
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--on-block-muted);
}

.dev-hero__accent {
  display: flex;
  gap: 3px;
  height: 8px;
}

.dev-hero__accent-bar {
  flex: 1;
}

.dev-body {
  padding: 0 20px 40px;
}

.dev-note {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  margin-top: 18px;
  padding: 12px;
  background: var(--accent-tint);
  color: var(--text);
  clip-path: polygon(0 0, calc(100% - 10px) 0, 100% 10px, 100% 100%, 0 100%);
}

.dev-note__tag {
  flex: 0 0 auto;
  padding: 3px 6px;
  background: var(--block);
  color: var(--on-block);
  font-size: 9px;
  font-weight: 800;
  letter-spacing: 0.08em;
}

.dev-note__text {
  font-size: 10px;
  line-height: 1.6;
  color: var(--text);
}

.dev-section {
  margin-top: 30px;
}

.dev-section__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
  padding-bottom: 9px;
  border-bottom: 2px solid var(--text);
}

.dev-section__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1;
  color: var(--text);
}

.dev-section__note {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.12em;
  color: var(--muted);
  text-align: right;
}

.dev-panel {
  padding: 14px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.dev-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.dev-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
}

.dev-row--wrap {
  flex-wrap: wrap;
}

.dev-chip-row {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  padding-bottom: 2px;
}

.dev-gap {
  height: 12px;
}

.dev-card {
  padding: 14px;
}

.dev-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.dev-card__title {
  display: block;
  margin-top: 10px;
  font-size: 21px;
  line-height: 1.1;
}

.dev-card__meta {
  display: block;
  margin-top: 6px;
  font-size: 10px;
  line-height: 1.5;
  color: var(--muted);
}

.dev-card--ink .dev-card__meta {
  color: var(--on-block-muted);
}

.dev-card--accent .dev-card__meta {
  color: var(--accent-ink);
  opacity: 0.62;
}

.dev-card__foot {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 8px;
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.dev-card--ink .dev-card__foot {
  border-top-color: var(--on-block-line);
}

.dev-card__code {
  font-size: 26px;
  color: var(--muted-2);
}

.dev-icon-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 14px;
}

.dev-icon-cell {
  display: flex;
  width: calc(25% - 5px);
  flex-direction: column;
  align-items: center;
  gap: 5px;
  padding: 9px 4px;
  background: var(--fill);
}

.dev-icon-cell__label {
  overflow: hidden;
  max-width: 100%;
  font-family: var(--font-num);
  font-size: 8px;
  letter-spacing: 0.02em;
  color: var(--muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dev-score {
  display: flex;
  align-items: stretch;
  gap: 8px;
  padding: 16px 14px;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, calc(100% - 18px) 0, 100% 18px, 100% 100%, 0 100%);
}

.dev-score__team {
  display: flex;
  flex: 1;
  min-width: 0;
  flex-direction: column;
  justify-content: center;
}

.dev-score__team--right {
  align-items: flex-end;
  text-align: right;
}

.dev-score__serve {
  align-self: flex-start;
  margin-bottom: 6px;
  padding: 3px 6px;
  background: var(--accent);
  color: var(--accent-ink);
  font-size: 9px;
  font-weight: 800;
}

.dev-score__name {
  font-size: 20px;
  line-height: 1.1;
}

.dev-score__en {
  display: block;
  margin-top: 4px;
  font-size: 8px;
  letter-spacing: 0.08em;
  color: var(--on-block-muted);
}

.dev-score__main {
  display: flex;
  flex: 0 0 auto;
  flex-direction: column;
  align-items: center;
  justify-content: center;
}

.dev-score .score-display {
  font-size: 58px;
  color: var(--accent);
}

.dev-score__game {
  display: block;
  margin-top: 4px;
  font-size: 8px;
  letter-spacing: 0.1em;
  color: var(--on-block-muted);
}

.dev-modal-sample {
  display: flex;
  justify-content: center;
  padding: 6px 0 2px;
}

.dev-modal-text {
  display: block;
  font-size: 12px;
  line-height: 1.7;
  color: var(--muted);
}

.dev-modal-metrics {
  margin-top: 14px;
}

.dev-type {
  padding: 16px 14px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.dev-type__display {
  display: block;
  font-size: 34px;
  line-height: 1.05;
  color: var(--text);
}

.dev-type__display-cn {
  display: block;
  margin-top: 8px;
  font-size: 20px;
  line-height: 1.2;
  color: var(--text);
}

.dev-type__num {
  display: block;
  margin-top: 14px;
  font-size: 38px;
  color: var(--text);
}

.dev-type__body {
  display: block;
  margin-top: 10px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--muted);
}

.dev-type__label {
  display: block;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
  font-size: 8px;
  letter-spacing: 0.12em;
  color: var(--muted);
}

.dev-foot {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-top: 34px;
  padding-top: 16px;
  border-top: 2px solid var(--text);
}

.dev-foot__mark {
  font-size: 10px;
  letter-spacing: 0.12em;
  color: var(--text);
}

.dev-foot__text {
  font-size: 9px;
  line-height: 1.6;
  color: var(--muted);
  text-align: right;
}
</style>
