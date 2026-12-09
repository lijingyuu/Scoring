<template>
  <view class="page" :style="pageStyle">
    <view class="header">
      <text class="back-btn safe-back-btn" @click="goBack">返回</text>
      <text class="title">创建比赛</text>
    </view>

    <view class="form-panel">
      <input class="input" v-model="form.name" placeholder="比赛名称（必填）" />
      <input class="input" v-model="form.location" placeholder="比赛地点（选填）" />

      <view class="section">
        <view class="section-title">参赛形式</view>
        <view class="segment">
          <view class="segment-item" :class="{ active: form.participantType === 0 }" @click="setParticipantType(0)">个人赛</view>
          <view class="segment-item" :class="{ active: form.participantType === 1 }" @click="setParticipantType(1)">团体赛</view>
        </view>
      </view>

      <view class="section" v-if="isIndividual">
        <view class="section-head">
          <text class="section-title">多组别设置</text>
          <view class="segment compact">
            <view class="segment-item" :class="{ active: !divisionsEnabled }" @click="setDivisionsEnabled(false)">关</view>
            <view class="segment-item" :class="{ active: divisionsEnabled }" @click="setDivisionsEnabled(true)">开</view>
          </view>
        </view>
        <text class="hint" v-if="divisionsEnabled">同一赛事分男单、女单、男双等多个组别，每组独立选手与赛制规则</text>
      </view>

      <view class="section" v-if="!isIndividual">
        <view class="section-title">团体模板</view>
        <view class="template-list">
          <view class="template-card" :class="{ active: form.teamMatchTemplate === 1 }" @click="setTeamMatchTemplate(1)">
            <text class="template-name">苏迪曼杯五项</text>
            <text class="template-desc">男单、女单、男双、女双、混双</text>
            <view class="template-items">
              <text class="template-item" v-for="item in teamMatchItems" :key="item.code">{{ item.name }}</text>
            </view>
          </view>
          <view class="template-card" :class="{ active: form.teamMatchTemplate === 2 }" @click="setTeamMatchTemplate(2)">
            <text class="template-name">人员流转追分赛</text>
            <text class="template-desc">全程双打，1+2、2+3，最后循环回第 1 人</text>
          </view>
          <view class="template-card" :class="{ active: form.teamMatchTemplate === 3 }" @click="setTeamMatchTemplate(3)">
            <text class="template-name">自定义多项</text>
            <text class="template-desc">3 项 / 5 项 / 7 项，自由选择每项类型</text>
          </view>
        </view>
        <view class="rule-row" v-if="isRelayTemplate">
          <text class="rule-label">轮转人数</text>
          <view class="stepper">
            <view class="step-btn" @click="changeRelayMemberCount(-1)">-</view>
            <input class="step-input" type="number" :value="form.relayMemberCount" @input="setRelayMemberCount" />
            <view class="step-btn" @click="changeRelayMemberCount(1)">+</view>
          </view>
        </view>
        <text class="hint" v-if="isRelayTemplate">{{ relayHintText }}</text>

        <!-- 自定义多项配置区 -->
        <view v-if="isCustomTemplate">
          <view class="rule-row">
            <text class="rule-label">总项数</text>
            <view class="segment compact">
              <view class="segment-item" :class="{ active: customItemCount === 3 }" @click="setCustomItemCount(3)">3 项</view>
              <view class="segment-item" :class="{ active: customItemCount === 5 }" @click="setCustomItemCount(5)">5 项</view>
              <view class="segment-item" :class="{ active: customItemCount === 7 }" @click="setCustomItemCount(7)">7 项</view>
            </view>
          </view>
          <view class="custom-item-row" v-for="(type, idx) in customItemTypes" :key="idx">
            <text class="custom-item-label">第 {{ idx + 1 }} 项</text>
            <picker mode="selector" :range="customItemTypeOptions" range-key="label" :value="customItemTypeIndex(idx)" @change="onCustomItemTypeChange(idx, $event)">
              <view class="custom-item-picker">
                <text>{{ customItemTypeLabel(idx) }}</text>
                <text class="picker-arrow">▾</text>
              </view>
            </picker>
          </view>
        </view>
      </view>

      <view class="section" v-if="!divisionMode">
        <view class="section-title">赛制</view>
          <view class="segment">
            <view class="segment-item" :class="{ active: form.tournamentType === 0 }" @click="setTournamentType(0)">淘汰赛</view>
            <view class="segment-item" :class="{ active: form.tournamentType === 1 }" @click="setTournamentType(1)">小组+淘汰</view>
            <view class="segment-item" :class="{ active: form.tournamentType === 2 }" @click="setTournamentType(2)">循环赛</view>
          </view>
          <view class="rule-row" v-if="form.tournamentType !== 2">
            <text class="rule-label">季军赛</text>
            <view class="segment compact">
              <view class="segment-item" :class="{ active: !form.thirdPlaceEnabled }" @click="setThirdPlaceEnabled(false)">不需要</view>
              <view class="segment-item" :class="{ active: form.thirdPlaceEnabled }" @click="setThirdPlaceEnabled(true)">需要</view>
            </view>
          </view>

        <template v-if="form.tournamentType === 2">
          <view class="rule-row">
            <text class="rule-label">循环模式</text>
            <view class="segment compact">
              <view class="segment-item" :class="{ active: form.roundRobinRounds === 1 }" @click="form.roundRobinRounds = 1">单循环</view>
              <view class="segment-item" :class="{ active: form.roundRobinRounds === 2 }" @click="form.roundRobinRounds = 2">双循环</view>
            </view>
          </view>
          <view class="hint">{{ participantCount }} {{ participantUnit }}，预计 {{ estimatedLeagueMatches }} 场比赛</view>
        </template>

        <template v-if="form.tournamentType === 1">
          <view class="rule-row">
            <text class="rule-label">淘汰名额</text>
            <view class="segment compact">
              <view class="segment-item" :class="{ active: form.knockoutSlots === 4 }" @click="setKnockoutSlots(4)">4</view>
              <view class="segment-item" :class="{ active: form.knockoutSlots === 8 }" @click="setKnockoutSlots(8)">8</view>
              <view class="segment-item" :class="{ active: form.knockoutSlots === 16 }" @click="setKnockoutSlots(16)">16</view>
            </view>
          </view>
          <view class="rule-row">
            <text class="rule-label">每组出线</text>
            <view class="stepper">
              <view class="step-btn" @click="form.qualifiersPerGroup = Math.max(1, form.qualifiersPerGroup - 1)">-</view>
              <input class="step-input" type="number" :value="form.qualifiersPerGroup" @input="setQualifiersPerGroup" />
              <view class="step-btn" @click="form.qualifiersPerGroup = Math.min(2, form.qualifiersPerGroup + 1)">+</view>
            </view>
          </view>
          <view class="hint">预计 {{ groupCount }} 组，每组约 {{ estimatedGroupSize }} {{ participantUnit }}</view>
        </template>

      </view>

      <view class="section" v-if="divisionMode">
        <view class="section-head">
          <text class="section-title">组别</text>
          <text class="section-meta">已添加 {{ divisionDrafts.length }} 个</text>
        </view>

        <scroll-view class="division-scroll" scroll-x>
          <view class="division-chips">
            <view
              v-for="(d, dIndex) in divisionDrafts"
              :key="d.id"
              class="division-chip"
              :class="{ active: activeDivision && activeDivision.id === d.id }"
              @click="selectDivision(d)"
            >{{ d.name.trim() || ('组别' + (dIndex + 1)) }}</view>
            <view class="division-chip add" v-if="divisionDrafts.length < 16" @click="addDivision">＋添加</view>
          </view>
        </scroll-view>

        <template v-if="activeDivision">
           <input class="input" v-model="activeDivision.name" maxlength="64" placeholder="组别名称（如：男单组）" />
          <view class="division-remove-row" v-if="divisionDrafts.length > 1">
            <text
              class="division-remove"
              @click="removeDivision(divisionDrafts.indexOf(activeDivision))"
            >删除该组别</text>
          </view>

          <view class="rule-row">
            <text class="rule-label">赛制</text>
            <view class="segment segment-types">
              <view class="segment-item" :class="{ active: activeDivision.tournamentType === 0 }" @click="setDivisionTournamentType(0)">淘汰赛</view>
              <view class="segment-item" :class="{ active: activeDivision.tournamentType === 1 }" @click="setDivisionTournamentType(1)">小组+淘汰</view>
              <view class="segment-item" :class="{ active: activeDivision.tournamentType === 2 }" @click="setDivisionTournamentType(2)">循环赛</view>
            </view>
          </view>

          <view class="rule-row" v-if="activeDivision.tournamentType !== 2">
            <text class="rule-label">季军赛</text>
            <view class="segment compact">
              <view class="segment-item" :class="{ active: !activeDivision.thirdPlaceEnabled }" @click="setDivisionThirdPlaceEnabled(false)">不需要</view>
              <view class="segment-item" :class="{ active: activeDivision.thirdPlaceEnabled }" @click="setDivisionThirdPlaceEnabled(true)">需要</view>
            </view>
          </view>

          <template v-if="activeDivision.tournamentType === 2">
            <view class="rule-row">
              <text class="rule-label">循环模式</text>
              <view class="segment compact">
                <view class="segment-item" :class="{ active: activeDivision.roundRobinRounds === 1 }" @click="activeDivision.roundRobinRounds = 1">单循环</view>
                <view class="segment-item" :class="{ active: activeDivision.roundRobinRounds === 2 }" @click="activeDivision.roundRobinRounds = 2">双循环</view>
              </view>
            </view>
            <view class="hint">{{ activeDivisionPlayerCount }} 人，预计 {{ activeDivisionLeagueMatches }} 场比赛</view>
          </template>

          <template v-if="activeDivision.tournamentType === 1">
            <view class="rule-row">
              <text class="rule-label">淘汰名额</text>
              <view class="segment compact">
                <view class="segment-item" :class="{ active: activeDivision.knockoutSlots === 4 }" @click="activeDivision.knockoutSlots = 4">4</view>
                <view class="segment-item" :class="{ active: activeDivision.knockoutSlots === 8 }" @click="activeDivision.knockoutSlots = 8">8</view>
                <view class="segment-item" :class="{ active: activeDivision.knockoutSlots === 16 }" @click="activeDivision.knockoutSlots = 16">16</view>
              </view>
            </view>
            <view class="rule-row">
              <text class="rule-label">每组出线</text>
              <view class="stepper">
                <view class="step-btn" @click="activeDivision.qualifiersPerGroup = Math.max(1, activeDivision.qualifiersPerGroup - 1)">-</view>
                <input class="step-input" type="number" :value="activeDivision.qualifiersPerGroup" @input="setDivisionQualifiersPerGroup" />
                <view class="step-btn" @click="activeDivision.qualifiersPerGroup = Math.min(2, activeDivision.qualifiersPerGroup + 1)">+</view>
              </view>
            </view>
            <view class="hint">预计 {{ activeDivisionGroupCount }} 组，每组约 {{ activeDivisionEstimatedGroupSize }} 人</view>
          </template>

          <view class="rule-subsection">
            <view class="rule-subtitle">{{ activeDivision.tournamentType === 1 ? '小组赛规则' : '计分规则' }}</view>
            <view class="segment">
              <view class="segment-item" :class="{ active: activeDivision.rule.bestOf === 1 }" @click="setDivisionBestOf('rule', 1)">一局</view>
              <view class="segment-item" :class="{ active: activeDivision.rule.bestOf === 3 }" @click="setDivisionBestOf('rule', 3)">三局</view>
              <view class="segment-item" :class="{ active: activeDivision.rule.bestOf === 5 }" @click="setDivisionBestOf('rule', 5)">五局</view>
            </view>
            <view class="rule-row">
              <text class="rule-label">基础胜分</text>
              <view class="stepper">
                <view class="step-btn" @click="changeDivisionPointsToWin('rule', -1)">-</view>
                <input class="step-input" type="number" :value="activeDivision.rule.pointsToWin" @input="setDivisionPointsToWin('rule', $event)" />
                <view class="step-btn" @click="changeDivisionPointsToWin('rule', 1)">+</view>
              </view>
            </view>
            <view class="rule-row">
              <text class="rule-label">追分机制</text>
              <view class="segment compact">
                <view class="segment-item" :class="{ active: activeDivision.rule.enableDeuce }" @click="activeDivision.rule.enableDeuce = true">开启</view>
                <view class="segment-item" :class="{ active: !activeDivision.rule.enableDeuce }" @click="activeDivision.rule.enableDeuce = false">关闭</view>
              </view>
            </view>
            <view class="rule-row" v-if="activeDivision.rule.enableDeuce">
              <text class="rule-label">封顶分</text>
              <view class="stepper">
                <view class="step-btn" @click="changeDivisionCapPoint('rule', -1)">-</view>
                <input class="step-input" type="number" :value="activeDivision.rule.capPoint" @input="setDivisionCapPoint('rule', $event)" />
                <view class="step-btn" @click="changeDivisionCapPoint('rule', 1)">+</view>
              </view>
            </view>
          </view>

          <view class="rule-subsection" v-if="activeDivision.tournamentType === 1">
            <view class="rule-subtitle">淘汰赛规则</view>
            <view class="segment">
              <view class="segment-item" :class="{ active: activeDivision.knockoutRule.bestOf === 1 }" @click="setDivisionBestOf('knockoutRule', 1)">一局</view>
              <view class="segment-item" :class="{ active: activeDivision.knockoutRule.bestOf === 3 }" @click="setDivisionBestOf('knockoutRule', 3)">三局</view>
              <view class="segment-item" :class="{ active: activeDivision.knockoutRule.bestOf === 5 }" @click="setDivisionBestOf('knockoutRule', 5)">五局</view>
            </view>
            <view class="rule-row">
              <text class="rule-label">基础胜分</text>
              <view class="stepper">
                <view class="step-btn" @click="changeDivisionPointsToWin('knockoutRule', -1)">-</view>
                <input class="step-input" type="number" :value="activeDivision.knockoutRule.pointsToWin" @input="setDivisionPointsToWin('knockoutRule', $event)" />
                <view class="step-btn" @click="changeDivisionPointsToWin('knockoutRule', 1)">+</view>
              </view>
            </view>
            <view class="rule-row">
              <text class="rule-label">追分机制</text>
              <view class="segment compact">
                <view class="segment-item" :class="{ active: activeDivision.knockoutRule.enableDeuce }" @click="activeDivision.knockoutRule.enableDeuce = true">开启</view>
                <view class="segment-item" :class="{ active: !activeDivision.knockoutRule.enableDeuce }" @click="activeDivision.knockoutRule.enableDeuce = false">关闭</view>
              </view>
            </view>
            <view class="rule-row" v-if="activeDivision.knockoutRule.enableDeuce">
              <text class="rule-label">封顶分</text>
              <view class="stepper">
                <view class="step-btn" @click="changeDivisionCapPoint('knockoutRule', -1)">-</view>
                <input class="step-input" type="number" :value="activeDivision.knockoutRule.capPoint" @input="setDivisionCapPoint('knockoutRule', $event)" />
                <view class="step-btn" @click="changeDivisionCapPoint('knockoutRule', 1)">+</view>
              </view>
            </view>
          </view>

        </template>
      </view>

      <view class="section ranking-section" v-if="showRankingConfig">
        <view class="section-title compact-title">{{ rankingTitle }}</view>
        <view class="template-list">
          <view
            class="template-card"
            v-for="option in badmintonRankingOptions"
            :key="option.value"
            :class="{ active: form.rankingTemplate === option.value, disabled: option.disabled }"
            @click="selectRankingTemplate(option)"
          >
            <text class="template-name">{{ option.name }}</text>
            <text class="template-desc">{{ option.desc }}</text>
          </view>
        </view>
      </view>

      <view class="section" v-if="!divisionMode && form.tournamentType === 1">
        <view class="section-title">规则</view>
        <view class="rule-subsection">
          <view class="rule-subtitle">小组赛规则</view>
          <view class="segment" v-if="!isRelayTemplate">
            <view class="segment-item" :class="{ active: form.groupRule.bestOf === 1 }" @click="setBestOf('groupRule', 1)">一局</view>
            <view class="segment-item" :class="{ active: form.groupRule.bestOf === 3 }" @click="setBestOf('groupRule', 3)">三局</view>
            <view class="segment-item" :class="{ active: form.groupRule.bestOf === 5 }" @click="setBestOf('groupRule', 5)">五局</view>
          </view>
          <view class="rule-row">
            <text class="rule-label">{{ rulePointsLabel }}</text>
            <view class="stepper">
              <view class="step-btn" @click="changePointsToWin('groupRule', -1)">-</view>
              <input class="step-input" type="number" :value="form.groupRule.pointsToWin" @input="setPointsToWin('groupRule', $event)" />
              <view class="step-btn" @click="changePointsToWin('groupRule', 1)">+</view>
            </view>
          </view>
          <view class="rule-row" v-if="!isRelayTemplate">
            <text class="rule-label">追分机制</text>
            <view class="segment compact">
              <view class="segment-item" :class="{ active: form.groupRule.enableDeuce }" @click="form.groupRule.enableDeuce = true">开启</view>
              <view class="segment-item" :class="{ active: !form.groupRule.enableDeuce }" @click="form.groupRule.enableDeuce = false">关闭</view>
            </view>
          </view>
          <view class="rule-row" v-if="!isRelayTemplate && form.groupRule.enableDeuce">
            <text class="rule-label">封顶分</text>
            <view class="stepper">
              <view class="step-btn" @click="changeCapPoint('groupRule', -1)">-</view>
              <input class="step-input" type="number" :value="form.groupRule.capPoint" @input="setCapPoint('groupRule', $event)" />
              <view class="step-btn" @click="changeCapPoint('groupRule', 1)">+</view>
            </view>
          </view>
        </view>

        <view class="rule-subsection">
          <view class="rule-subtitle">淘汰赛规则</view>
          <view class="segment" v-if="!isRelayTemplate">
            <view class="segment-item" :class="{ active: form.knockoutRule.bestOf === 1 }" @click="setBestOf('knockoutRule', 1)">一局</view>
            <view class="segment-item" :class="{ active: form.knockoutRule.bestOf === 3 }" @click="setBestOf('knockoutRule', 3)">三局</view>
            <view class="segment-item" :class="{ active: form.knockoutRule.bestOf === 5 }" @click="setBestOf('knockoutRule', 5)">五局</view>
          </view>
          <view class="rule-row">
            <text class="rule-label">{{ rulePointsLabel }}</text>
            <view class="stepper">
              <view class="step-btn" @click="changePointsToWin('knockoutRule', -1)">-</view>
              <input class="step-input" type="number" :value="form.knockoutRule.pointsToWin" @input="setPointsToWin('knockoutRule', $event)" />
              <view class="step-btn" @click="changePointsToWin('knockoutRule', 1)">+</view>
            </view>
          </view>
          <view class="rule-row" v-if="!isRelayTemplate">
            <text class="rule-label">追分机制</text>
            <view class="segment compact">
              <view class="segment-item" :class="{ active: form.knockoutRule.enableDeuce }" @click="form.knockoutRule.enableDeuce = true">开启</view>
              <view class="segment-item" :class="{ active: !form.knockoutRule.enableDeuce }" @click="form.knockoutRule.enableDeuce = false">关闭</view>
            </view>
          </view>
          <view class="rule-row" v-if="!isRelayTemplate && form.knockoutRule.enableDeuce">
            <text class="rule-label">封顶分</text>
            <view class="stepper">
              <view class="step-btn" @click="changeCapPoint('knockoutRule', -1)">-</view>
              <input class="step-input" type="number" :value="form.knockoutRule.capPoint" @input="setCapPoint('knockoutRule', $event)" />
              <view class="step-btn" @click="changeCapPoint('knockoutRule', 1)">+</view>
            </view>
          </view>
        </view>
      </view>

      <view class="section" v-else-if="!divisionMode">
        <view class="section-title">规则</view>
        <view class="segment" v-if="!isRelayTemplate">
          <view class="segment-item" :class="{ active: form.rule.bestOf === 1 }" @click="setBestOf('rule', 1)">一局</view>
          <view class="segment-item" :class="{ active: form.rule.bestOf === 3 }" @click="setBestOf('rule', 3)">三局</view>
          <view class="segment-item" :class="{ active: form.rule.bestOf === 5 }" @click="setBestOf('rule', 5)">五局</view>
        </view>
        <view class="rule-row">
          <text class="rule-label">{{ rulePointsLabel }}</text>
          <view class="stepper">
            <view class="step-btn" @click="changePointsToWin('rule', -1)">-</view>
            <input class="step-input" type="number" :value="form.rule.pointsToWin" @input="setPointsToWin('rule', $event)" />
            <view class="step-btn" @click="changePointsToWin('rule', 1)">+</view>
          </view>
        </view>
        <view class="rule-row" v-if="!isRelayTemplate">
          <text class="rule-label">追分机制</text>
          <view class="segment compact">
            <view class="segment-item" :class="{ active: form.rule.enableDeuce }" @click="form.rule.enableDeuce = true">开启</view>
            <view class="segment-item" :class="{ active: !form.rule.enableDeuce }" @click="form.rule.enableDeuce = false">关闭</view>
          </view>
        </view>
        <view class="rule-row" v-if="!isRelayTemplate && form.rule.enableDeuce">
          <text class="rule-label">封顶分</text>
          <view class="stepper">
            <view class="step-btn" @click="changeCapPoint('rule', -1)">-</view>
            <input class="step-input" type="number" :value="form.rule.capPoint" @input="setCapPoint('rule', $event)" />
            <view class="step-btn" @click="changeCapPoint('rule', 1)">+</view>
          </view>
        </view>
      </view>

      <view class="section">
        <view class="section-title">裁判设置</view>
        <input class="input" v-model="form.refereePassword" type="number" maxlength="12" placeholder="裁判密码（至少8位数字，选填）" />
        <input class="input admin-referee-input" v-model="form.adminRefereePassword" type="number" maxlength="12" placeholder="赛务编排密码（8~12位数字，选填，用于出线与排签）" />
        <text class="hint">设置现场裁判密码后，裁判可记分操作。赛务编排密码用于小组出线与排签管理，需同时设置且不得与裁判密码相同。</text>
      </view>

      <view class="section player-section" v-if="isIndividual">
        <view class="section-head">
          <text class="section-title">选手录入</text>
          <text class="section-meta">
            {{ divisionMode && activeDivision ? ((activeDivision.name.trim() || '当前组别') + ' · ') : '' }}已识别 {{ divisionMode ? activeDivisionPlayerCount : participantCount }} {{ activeEntryDoubles ? '组' : '人' }}
          </text>
        </view>
        <view class="segment compact entry-type-segment">
          <view class="segment-item" :class="{ active: !activeEntryDoubles }" @click="setEntryType('singles')">单打</view>
          <view class="segment-item" :class="{ active: activeEntryDoubles }" @click="setEntryType('doubles')">双打</view>
        </view>
        <template v-if="divisionMode && activeDivision">
          <textarea
            class="textarea player-textarea"
            v-model="activeDivision.playersText"
            :placeholder="playerTextareaPlaceholder"
          />
        </template>
        <template v-else-if="!divisionMode">
          <textarea
            class="textarea player-textarea"
            v-model="form.players"
            :placeholder="playerTextareaPlaceholder"
          />
        </template>
        <text class="hint">{{ playerInputHint }}</text>
      </view>

      <view class="section team-section" v-else-if="!isIndividual">
        <view class="section-head">
          <text class="section-title">参赛队伍</text>
          <text class="section-meta">已添加 {{ form.teams.length }} 支</text>
        </view>

        <view class="team-list" v-if="form.teams.length">
          <view class="team-card" v-for="(team, index) in form.teams" :key="team.id">
            <view class="team-seed">
              <text class="team-seed-label">种子序号</text>
              <input class="team-seed-input" type="number" v-model="team.seed" placeholder="-" />
            </view>
            <view class="team-main">
              <text class="team-name">{{ team.name }}</text>
              <text class="team-desc">{{ team.members.length }} 人 / 队长 {{ captainName(team) }}</text>
            </view>
            <view class="team-actions">
              <text class="team-action" @click="openEditor(index)">编辑</text>
              <text class="team-action danger" @click="removeTeam(index)">删除</text>
            </view>
          </view>
        </view>
        <text class="hint" v-if="form.teams.length">种子序号选填、不能重复；设置后种子队伍优先定位，其余队伍随机抽签</text>
        <view class="empty-card" v-else>
          <text class="empty-title">还没有队伍</text>
          <text class="empty-desc">{{ emptyTeamDesc }}</text>
        </view>
      </view>

      <button v-if="isIndividual" class="submit-btn" :loading="submitting" :disabled="submitting" @click="createTournament">生成比赛</button>
    </view>

    <view class="footer-bar" v-if="!isIndividual">
      <button class="ghost-btn" @click="openEditor()">添加队伍</button>
      <button class="primary-btn" :loading="submitting" :disabled="submitting" @click="createTournament">生成比赛</button>
    </view>

    <view class="editor-mask" v-if="editorVisible" @click="closeEditor">
      <view class="editor-panel" @click.stop>
        <view class="editor-header">
          <text class="editor-title">{{ editorTitle }}</text>
          <text class="editor-close" @click="closeEditor">x</text>
        </view>
        <scroll-view class="editor-scroll" scroll-y>
          <input class="input" v-model="teamDraft.name" placeholder="队伍名称" />

          <view class="segment editor-mode-segment">
            <view class="segment-item" :class="{ active: editorTab === 'paste' }" @click="editorTab = 'paste'">快速粘贴</view>
            <view class="segment-item" :class="{ active: editorTab === 'manual' }" @click="editorTab = 'manual'">逐个输入</view>
          </view>

          <template v-if="editorTab === 'paste'">
            <textarea
              class="textarea paste-textarea"
              v-model="quickPasteText"
              :maxlength="-1"
              placeholder="每行一名队员，也可用逗号、顿号、空格分隔；行首序号自动忽略，第一名默认队长"
            />
            <button class="primary-btn paste-btn" @click="applyQuickPaste">生成名单</button>
          </template>

          <template v-else>
            <view class="draft-tools">
              <button class="sample-btn" @click="fillTestMembers('A')">样例A</button>
              <button class="sample-btn" @click="fillTestMembers('B')">样例B</button>
              <button class="sample-btn" @click="fillTestMembers('C')">样例C</button>
              <button class="sample-btn" @click="addDraftMember">添加成员</button>
            </view>

            <view class="member-list">
              <view class="member-row" v-for="(member, index) in visibleDraftMembers" :key="index">
                <text class="member-no">{{ index + 1 }}</text>
                <input class="member-input name" v-model="member.name" :placeholder="memberPlaceholder(index)" />
                <view class="member-toggle captain" :class="{ active: teamDraft.captainIndex === index }" @click="setCaptain(index)">队长</view>
              </view>
            </view>
          </template>
        </scroll-view>
        <view class="editor-footer">
          <button class="ghost-btn" @click="closeEditor">取消</button>
          <button class="primary-btn" @click="saveTeam">确定</button>
        </view>
      </view>
    </view>

    <ProfileGatePopup />
  </view>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import ProfileGatePopup from '@/components/ProfileGatePopup.vue'
import { guardProfileBeforeAction, requireProfile } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useActionLock } from '@/utils/interaction-guard'
import { request } from '@/utils/request'
import { MAX_MEMBER_NAME_LENGTH, parseTeamPasteNames } from './team-paste'
import {
  RANKING_CUSTOM_INPUT_PREFIX,
  RANKING_CUSTOM_RESULT_PREFIX,
  RELAY_RANKING_MODE,
  STANDARD_RANKING_MODE,
  TEAM_RANKING_MODE,
  defaultBaseTemplateForRankingMode,
  getRankingTemplateOptions,
  rankingStorageKey,
  summarizePriorities,
 } from '@/utils/ranking-options'

function buildBasePortraitPageStyle(extraTopRpx = 0) {
  let safeTopPx = 0
  try {
    const info = typeof uni.getWindowInfo === "function"
      ? uni.getWindowInfo()
      : uni.getSystemInfoSync()
    const safeInsetTop = Number(info?.safeAreaInsets?.top)
    if (Number.isFinite(safeInsetTop) && safeInsetTop > 0) {
      safeTopPx = safeInsetTop
    } else {
      const statusBarHeight = Number(info?.statusBarHeight)
      if (Number.isFinite(statusBarHeight) && statusBarHeight > 0) {
        safeTopPx = statusBarHeight
      }
    }
  } catch (_) {
    // noop
  }

  let extraTopPx = 0
  if (extraTopRpx > 0) {
    extraTopPx = Math.round(extraTopRpx / 2)
    try {
      if (typeof uni?.upx2px === "function") {
        const px = Number(uni.upx2px(extraTopRpx))
        if (Number.isFinite(px) && px > 0) {
          extraTopPx = px
        }
      }
    } catch (_) {
      // noop
    }
  }

  return {
    boxSizing: "border-box",
    paddingTop: `${safeTopPx + extraTopPx}px`,
  }
}

const pageStyle = buildBasePortraitPageStyle()
const submitting = ref(false)
const editorVisible = ref(false)
const editingIndex = ref(-1)
// 队伍弹窗录入方式：paste=快速粘贴 / manual=逐个输入；新建默认快速粘贴，编辑已有队伍默认逐个输入
const editorTab = ref('paste')
const quickPasteText = ref('')
const seed = ref(1)
const { begin: beginNav } = useActionLock(500)
const customRankingKey = 'create_badminton_ranking'

const form = reactive({
  name: '',
  location: '',
  players: '',
  entryType: 'singles',
  participantType: 0,
  teamMatchTemplate: 1,
  relayMemberCount: 6,
  tournamentType: 0,
  knockoutSlots: 8,
  qualifiersPerGroup: 2,
  roundRobinRounds: 1,
  rankingTemplate: 'BWF_BADMINTON',
  rankingBaseTemplate: 'BADMINTON_COMMON_1',
  rankingPriorities: [],
  thirdPlaceEnabled: false,
  refereePassword: '',
  adminRefereePassword: '',
  teams: [],
  rule: {
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
  },
  groupRule: {
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
  },
  knockoutRule: {
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
  },
})

const divisionsEnabled = ref(false)
const divisionDrafts = reactive([])
const activeDivisionId = ref(0)
let nextDivisionId = 1

function createDivisionDraft() {
  return {
    id: nextDivisionId++,
    name: '',
    entryType: 'singles',
    playersText: '',
    tournamentType: 0,
    knockoutSlots: 8,
    qualifiersPerGroup: 2,
    roundRobinRounds: 1,
    thirdPlaceEnabled: false,
    rule: { bestOf: 3, gamesToWin: 2, pointsToWin: 21, enableDeuce: true, capPoint: 30 },
    // 小组+淘汰赛制的组别：淘汰阶段规则单独配置（与单组别页面的 groupRule/knockoutRule 对应）
    knockoutRule: { bestOf: 3, gamesToWin: 2, pointsToWin: 21, enableDeuce: true, capPoint: 30 },
  }
}

const teamDraft = reactive(createEmptyDraft())
// 自定义多项团体赛配置
const customItemCount = ref(3)
// 自定义多项的默认项类型：单打、双打交替（奇数位单打，偶数位双打）
const customItemTypes = ref(['S', 'D', 'S'])

const CUSTOM_ITEM_TYPE_OPTIONS = [
  { label: '单打', value: 'S' },
  { label: '双打', value: 'D' },
  { label: '男单 (MS)', value: 'MS' },
  { label: '女单 (WS)', value: 'WS' },
  { label: '男双 (MD)', value: 'MD' },
  { label: '女双 (WD)', value: 'WD' },
  { label: '混双 (XD)', value: 'XD' },
]
const customItemTypeOptions = CUSTOM_ITEM_TYPE_OPTIONS

function customItemTypeIndex(idx) {
  const val = customItemTypes.value[idx] || 'S'
  const i = CUSTOM_ITEM_TYPE_OPTIONS.findIndex(o => o.value === val)
  return i >= 0 ? i : 0
}

function customItemTypeLabel(idx) {
  const val = customItemTypes.value[idx] || 'S'
  const opt = CUSTOM_ITEM_TYPE_OPTIONS.find(o => o.value === val)
  return opt ? opt.label : val
}

function onCustomItemTypeChange(idx, event) {
  const i = Number(event.detail.value)
  const types = [...customItemTypes.value]
  types[idx] = CUSTOM_ITEM_TYPE_OPTIONS[i].value
  customItemTypes.value = types
}

function setCustomItemCount(count) {
  customItemCount.value = count
  const current = customItemTypes.value
  if (current.length < count) {
    // 新增槽位按绝对位置交替填充默认值：奇数位单打、偶数位双打（3项=单双单，5项=单双单双单，7项同理）
    customItemTypes.value = Array.from({ length: count }, (_, i) =>
      i < current.length ? current[i] : (i % 2 === 0 ? 'S' : 'D'),
    )
  } else {
    customItemTypes.value = current.slice(0, count)
  }
}
// Creation page preview only; the lineup page renders items returned by the backend API.
const teamMatchItems = [
  { code: 'MS', name: '男单', playerCount: 1 },
  { code: 'WS', name: '女单', playerCount: 1 },
  { code: 'MD', name: '男双', playerCount: 2 },
  { code: 'WD', name: '女双', playerCount: 2 },
  { code: 'XD', name: '混双', playerCount: 2 },
]
const isIndividual = computed(() => form.participantType === 0)

// 个人赛单/双打：双打时每行一组两人，成员明细随创建请求落库（四半区沙盘数据源）
const activeEntryDoubles = computed(() => (divisionMode.value
  ? activeDivision.value?.entryType === 'doubles'
  : form.entryType === 'doubles'))

function setEntryType(type) {
  const normalized = type === 'doubles' ? 'doubles' : 'singles'
  if (divisionMode.value && activeDivision.value) {
    activeDivision.value.entryType = normalized
  } else {
    form.entryType = normalized
  }
}

const playerTextareaPlaceholder = computed(() => {
  if (activeEntryDoubles.value) {
    const suffix = '，两名选手用空格、逗号或 / 分隔，例如：1 张三 李四'
    if (divisionMode.value && activeDivision.value) {
      return '每行一组双打（' + (activeDivision.value.name.trim() || '当前组别') + '）' + suffix
    }
    return '每行一组双打' + suffix
  }
  if (divisionMode.value && activeDivision.value) {
    return '每行一名选手（' + (activeDivision.value.name.trim() || '当前组别') + '），可在前面加种子序号，例如：1 张三'
  }
  return '每行一名选手，可在前面加种子序号，例如：1 张三'
})

const playerInputHint = computed(() => (activeEntryDoubles.value
  ? '每行一组（两名选手），行首可加种子序号；组合名将自动生成为「选手A/选手B」'
  : '每行一名选手，可在姓名左侧添加种子序号，例如：1 张三'))
const isRelayTemplate = computed(() => !isIndividual.value && form.teamMatchTemplate === 2)
const isCustomTemplate = computed(() => !isIndividual.value && form.teamMatchTemplate === 3)
const divisionMode = computed(() => isIndividual.value && divisionsEnabled.value)
const activeDivision = computed(
  () => divisionDrafts.find((d) => d.id === activeDivisionId.value) || divisionDrafts[0] || null,
)
const activeDivisionPlayerCount = computed(() =>
  activeDivision.value ? parsePlayerEntries(activeDivision.value.playersText, activeDivision.value.entryType === 'doubles' ? 2 : 1).entries.length : 0,
)
const activeDivisionGroupCount = computed(() => {
  const d = activeDivision.value
  if (!d) return 1
  return Math.max(1, Math.floor(d.knockoutSlots / d.qualifiersPerGroup))
})
const activeDivisionEstimatedGroupSize = computed(() => {
  if (!activeDivisionPlayerCount.value) return '-'
  return Math.ceil(activeDivisionPlayerCount.value / activeDivisionGroupCount.value)
})
const activeDivisionLeagueMatches = computed(() => {
  const d = activeDivision.value
  const n = activeDivisionPlayerCount.value
  if (!d || d.tournamentType !== 2 || n < 2) return '-'
  return (n * (n - 1) / 2) * d.roundRobinRounds
})
const showRankingConfig = computed(() =>
  divisionMode.value
    ? divisionDrafts.some((d) => d.tournamentType === 1 || d.tournamentType === 2)
    : form.tournamentType === 1 || form.tournamentType === 2,
)
const rankingTitle = computed(() => {
  if (divisionMode.value) {
    if (activeDivision.value) {
      return activeDivision.value.tournamentType === 1 ? '小组赛排名规则' : '排名规则'
    }
    const hasGroup = divisionDrafts.some((d) => d.tournamentType === 1)
    return hasGroup ? '小组赛排名规则' : '排名规则'
  }
  return form.tournamentType === 1 ? '小组赛排名规则' : '排名规则'
})
const rankingCustomSummary = computed(() => summarizePriorities(form.rankingPriorities))
const badmintonRankingOptions = computed(() => getRankingTemplateOptions(
  isRelayTemplate.value
    ? RELAY_RANKING_MODE
    : (isIndividual.value ? STANDARD_RANKING_MODE : TEAM_RANKING_MODE),
  0,
  rankingCustomSummary.value,
))
const visibleDraftMembers = computed(() => teamDraft.members)
const groupCount = computed(() => Math.max(1, Math.floor(form.knockoutSlots / form.qualifiersPerGroup)))
const playerCount = computed(() => parsePlayerEntries(form.players, form.entryType === 'doubles' ? 2 : 1).entries.length)
const teamCount = computed(() => form.teams.length)
const participantCount = computed(() => (isIndividual.value ? playerCount.value : teamCount.value))
const participantUnit = computed(() => (isIndividual.value ? '人' : '队'))
const relayHintText = computed(() => `本赛事固定 ${form.relayMemberCount} 人轮转；队伍报名人数由主办方控制，可在不同场次选择不同队员。`)
const rulePointsLabel = computed(() => (isRelayTemplate.value ? '分段基准分' : '基础胜分'))
const emptyTeamDesc = computed(() => {
  if (isRelayTemplate.value) return '每队报名人数由主办方控制，并指定 1 名队长。'
  if (isCustomTemplate.value) return '每队至少 3 名成员，并指定 1 名队长。'
  return '每队至少 2 名成员，并指定 1 名队长。'
})
const editorTitle = computed(() => (editingIndex.value === -1 ? '新增队伍' : '编辑队伍'))
const estimatedGroupSize = computed(() => {
  if (!participantCount.value) return '-'
  return Math.ceil(participantCount.value / groupCount.value)
})
const estimatedLeagueMatches = computed(() => {
  const n = participantCount.value
  if (n < 2) return '-'
  return n * (n - 1) / 2 * form.roundRobinRounds
})

function goBack() {
  if (!beginNav()) return
  navigateBackOrHome()
}

function setParticipantType(type) {
  form.participantType = type
  if (type === 1) {
    form.teamMatchTemplate = 1
    divisionsEnabled.value = false
  }
  syncRankingTemplateForMode(true)
}

function setTeamMatchTemplate(template) {
  if (template !== 1 && template !== 2 && template !== 3) {
    uni.showToast({ title: '该模板尚未开放', icon: 'none' })
    return
  }
  form.teamMatchTemplate = template
  if (template === 2) {
    allMatchRules().forEach((rule) => {
      rule.bestOf = 1
      rule.gamesToWin = 1
      rule.enableDeuce = false
      rule.capPoint = Math.min(99, rule.pointsToWin + 1)
    })
  } else {
    allMatchRules().forEach((rule) => {
      rule.bestOf = 3
      rule.gamesToWin = 2
      rule.enableDeuce = true
      rule.capPoint = Math.max(rule.pointsToWin + 1, 30)
    })
  }
  if (template !== 3) {
    // 切换离开自定义模板时重置
    customItemCount.value = 3
    customItemTypes.value = ['S', 'D', 'S']
  }
  syncRankingTemplateForMode(true)
}

function setTournamentType(type) {
  form.tournamentType = type
  if (type === 2) {
    form.roundRobinRounds = 1
    form.thirdPlaceEnabled = false
  }
}

function selectRankingTemplate(option) {
  if (!option) return
  if (option.disabled) {
    uni.showToast({ title: '自定义规则暂未开放', icon: 'none' })
    return
  }
  if (option.value === 'CUSTOM') {
    openCustomRanking()
    return
  }
  form.rankingTemplate = option.value
  form.rankingBaseTemplate = option.value
  form.rankingPriorities = []
}

function defaultRankingTemplateForMode() {
  if (isIndividual.value) return 'BWF_BADMINTON'
  if (isRelayTemplate.value) return 'BADMINTON_RELAY_COMMON_1'
  return 'BADMINTON_TEAM_COMMON_1'
}

function syncRankingTemplateForMode(forceDefault = false) {
  const options = badmintonRankingOptions.value || []
  if (forceDefault || !options.some((option) => option.value === form.rankingTemplate && !option.disabled)) {
    form.rankingTemplate = defaultRankingTemplateForMode()
    form.rankingBaseTemplate = form.rankingTemplate
    form.rankingPriorities = []
  }
}

function rankingModeForCurrentForm() {
  if (isIndividual.value) return STANDARD_RANKING_MODE
  return isRelayTemplate.value ? RELAY_RANKING_MODE : TEAM_RANKING_MODE
}

function defaultCustomBaseTemplateForMode() {
  return defaultBaseTemplateForRankingMode(rankingModeForCurrentForm(), 0)
}

function openCustomRanking() {
  const mode = rankingModeForCurrentForm()
  const baseTemplate = form.rankingTemplate === 'CUSTOM'
    ? form.rankingBaseTemplate || defaultCustomBaseTemplateForMode()
    : defaultCustomBaseTemplateForMode()
  uni.setStorageSync(rankingStorageKey(RANKING_CUSTOM_INPUT_PREFIX, customRankingKey), {
    mode,
    baseTemplate,
    priorities: form.rankingTemplate === 'CUSTOM' ? form.rankingPriorities : [],
  })
  uni.navigateTo({
     url: '/pkg-create/custom-ranking?key='
      + encodeURIComponent(customRankingKey)
      + '&mode='
      + encodeURIComponent(mode),
  })
}

function consumeCustomRankingResult() {
  const key = rankingStorageKey(RANKING_CUSTOM_RESULT_PREFIX, customRankingKey)
  const result = uni.getStorageSync(key)
  if (!result || !Array.isArray(result.priorities) || !result.priorities.length) return
  uni.removeStorageSync(key)
  form.rankingTemplate = 'CUSTOM'
  form.rankingBaseTemplate = result.baseTemplate || defaultCustomBaseTemplateForMode()
  form.rankingPriorities = result.priorities
}

function setKnockoutSlots(slots) {
  form.knockoutSlots = slots
}

function setQualifiersPerGroup(event) {
  form.qualifiersPerGroup = Math.max(1, Math.min(2, Number(event.detail.value) || 1))
}

function changeRelayMemberCount(delta) {
  form.relayMemberCount = Math.max(3, Math.min(12, form.relayMemberCount + delta))
}

function setRelayMemberCount(event) {
  form.relayMemberCount = Math.max(3, Math.min(12, Number(event.detail.value) || 6))
}

function ruleByKey(ruleKey = 'rule') {
  return form[ruleKey] || form.rule
}

function allMatchRules() {
  return [form.rule, form.groupRule, form.knockoutRule]
}

function setBestOf(ruleKey, bestOf) {
  if (bestOf == null) {
    bestOf = ruleKey
    ruleKey = 'rule'
  }
  const rule = ruleByKey(ruleKey)
  rule.bestOf = bestOf
  rule.gamesToWin = Math.floor(bestOf / 2) + 1
}

function setPointsToWin(ruleKey, event) {
  if (event == null) {
    event = ruleKey
    ruleKey = 'rule'
  }
  const rule = ruleByKey(ruleKey)
  const value = Math.max(1, Math.min(99, Number(event.detail.value) || 1))
  rule.pointsToWin = value
  if (isRelayTemplate.value) {
    rule.capPoint = Math.min(99, value + 1)
    return
  }
  if (rule.capPoint <= value) rule.capPoint = Math.min(99, value + 1)
}

function changePointsToWin(ruleKey, delta) {
  if (delta == null) {
    delta = ruleKey
    ruleKey = 'rule'
  }
  const rule = ruleByKey(ruleKey)
  setPointsToWin(ruleKey, { detail: { value: rule.pointsToWin + delta } })
}

function setCapPoint(ruleKey, event) {
  if (event == null) {
    event = ruleKey
    ruleKey = 'rule'
  }
  const rule = ruleByKey(ruleKey)
  const min = rule.pointsToWin + 1
  rule.capPoint = Math.max(min, Math.min(99, Number(event.detail.value) || min))
}

function changeCapPoint(ruleKey, delta) {
  if (delta == null) {
    delta = ruleKey
    ruleKey = 'rule'
  }
  const rule = ruleByKey(ruleKey)
  setCapPoint(ruleKey, { detail: { value: rule.capPoint + delta } })
}

function setDivisionsEnabled(enabled) {
  if (!isIndividual.value) return
  if (divisionsEnabled.value === enabled) return
  divisionsEnabled.value = enabled
  if (divisionsEnabled.value && divisionDrafts.length === 0) {
    divisionDrafts.push(createDivisionDraft())
    divisionDrafts.push(createDivisionDraft())
    activeDivisionId.value = divisionDrafts[0].id
  }
}

function toggleDivisionsEnabled() {
  setDivisionsEnabled(!divisionsEnabled.value)
}

function selectDivision(d) {
  if (d) activeDivisionId.value = d.id
}

function addDivision() {
  if (divisionDrafts.length >= 16) {
    uni.showToast({ title: '组别数量最多为16', icon: 'none' })
    return
  }
  const draft = createDivisionDraft()
  divisionDrafts.push(draft)
  activeDivisionId.value = draft.id
}

function removeDivision(index) {
  const target = divisionDrafts[index]
  if (!target) return
  const divisionName = target.name?.trim() || `组别${index + 1}`
  uni.showModal({
    title: '确认删除',
    content: `确定要删除“${divisionName}”吗？`,
    confirmText: '删除',
    confirmColor: '#e5484d',
    cancelText: '取消',
    success: (res) => {
      if (res.confirm) {
        divisionDrafts.splice(index, 1)
        if (activeDivisionId.value === target.id) {
          const fallback = divisionDrafts[Math.max(0, index - 1)] || divisionDrafts[0]
          activeDivisionId.value = fallback ? fallback.id : 0
        }
      }
    },
  })
}

function setDivisionTournamentType(type) {
  const d = activeDivision.value
  if (!d) return
  d.tournamentType = type
  if (type === 2) {
    d.roundRobinRounds = 1
    d.thirdPlaceEnabled = false
  }
}

function setDivisionThirdPlaceEnabled(enabled) {
  const d = activeDivision.value
  if (!d) return
  if (enabled && d.tournamentType === 2) {
    uni.showToast({ title: '循环赛不支持季军赛', icon: 'none' })
    return
  }
  d.thirdPlaceEnabled = enabled
}

function setDivisionQualifiersPerGroup(event) {
  const d = activeDivision.value
  if (!d) return
  d.qualifiersPerGroup = Math.max(1, Math.min(2, Number(event.detail.value) || 2))
}

/** 取当前组别指定阶段的规则对象（stage: 'rule' 小组赛/默认，'knockoutRule' 淘汰赛） */
function divisionStageRule(stage) {
  const division = activeDivision.value
  if (!division) return null
  return (stage === 'knockoutRule' ? division.knockoutRule : division.rule) || division.rule
}

function setDivisionBestOf(stage, bestOf) {
  const rule = divisionStageRule(stage)
  if (!rule) return
  rule.bestOf = bestOf
  rule.gamesToWin = Math.floor(bestOf / 2) + 1
}

function setDivisionPointsToWinImpl(stage, value) {
  const rule = divisionStageRule(stage)
  if (!rule) return
  const v = Math.max(1, Math.min(99, value))
  rule.pointsToWin = v
  if (rule.capPoint <= v) rule.capPoint = Math.min(99, v + 1)
}

function setDivisionPointsToWin(stage, event) {
  setDivisionPointsToWinImpl(stage, Number(event.detail.value) || 1)
}

function changeDivisionPointsToWin(stage, delta) {
  const rule = divisionStageRule(stage)
  if (!rule) return
  setDivisionPointsToWinImpl(stage, rule.pointsToWin + delta)
}

function setDivisionCapPoint(stage, event) {
  const rule = divisionStageRule(stage)
  if (!rule) return
  const min = rule.pointsToWin + 1
  rule.capPoint = Math.max(min, Math.min(99, Number(event.detail.value) || min))
}

function changeDivisionCapPoint(stage, delta) {
  const rule = divisionStageRule(stage)
  if (!rule) return
  rule.capPoint = Math.max(rule.pointsToWin + 1, Math.min(99, rule.capPoint + delta))
}

function setThirdPlaceEnabled(enabled) {
  if (enabled && form.tournamentType === 2) {
    uni.showToast({ title: '循环赛不支持季军赛', icon: 'none' })
    form.thirdPlaceEnabled = false
    return
  }
  form.thirdPlaceEnabled = enabled
}

function memberPlaceholder(index) {
  return isRelayTemplate.value ? `第 ${index + 1} 位` : '成员姓名'
}

function parsePlayers(text) {
  return parsePlayerEntries(text, 1).entries
}

/**
 * 名单解析：playerCount=1 每行一名选手；playerCount=2 双打每行一组
 * （两名选手用空格/逗号/顿号/斜杠分隔，行首可带种子序号，如「1 张三 李四」）。
 * 返回 { entries, error }：双打行人数不等于 2 时该行跳过并带回 error 文案，
 * 提交前由调用方拦截；组合显示名自动生成为「选手A/选手B」。
 */
function parsePlayerEntries(text, playerCount) {
  const doubles = Number(playerCount) === 2
  const entries = []
  let error = ''
  String(text || '')
    .split(/[\n\r]+/)
    .map((line) => line.trim())
    .filter(Boolean)
    .forEach((line) => {
      const match = line.match(/^(\d+)[.\s、]?\s*(.+)$/)
      const seed = match ? parseInt(match[1], 10) : null
      const rest = match ? match[2].trim() : line
      if (!doubles) {
        entries.push({ name: rest, seed })
        return
      }
      const names = rest.split(/[\s,，、/]+/).map((part) => part.trim()).filter(Boolean)
      if (names.length !== 2 || names.some((name) => /^\d+$/.test(name))) {
        if (!error) error = '双打名单每行需两名选手（用空格、逗号或 / 分隔，姓名不能是纯数字）'
        return
      }
      entries.push({ name: names.join('/'), seed, members: names })
    })
  if (doubles && !error) {
    // 同组别内同一名选手不得出现在多个组合（跨组别参赛合法，不校验）
    const ownerByMember = new Map()
    for (const entry of entries) {
      for (const member of entry.members) {
        const owner = ownerByMember.get(member)
        if (owner) {
          error = '同一名选手不能出现在多个双打组合中：' + member + '（' + owner + ' / ' + entry.name + '）'
          break
        }
        ownerByMember.set(member, entry.name)
      }
      if (error) break
    }
  }
  return { entries, error }
}

function createEmptyDraft() {
  return {
    name: '',
    captainIndex: -1,
    // 原先这里固定 12 个槽位作为报名上限；现在保留默认槽位，但允许继续添加。
    members: Array.from({ length: 12 }, () => ({ name: '' })),
  }
}

function resetDraft() {
  const fresh = createEmptyDraft()
  teamDraft.name = fresh.name
  teamDraft.captainIndex = fresh.captainIndex
  teamDraft.members.splice(0, teamDraft.members.length, ...fresh.members)
  quickPasteText.value = ''
}

function openEditor(index = -1) {
  editingIndex.value = index
  resetDraft()
  // 编辑已有队伍默认回到逐个输入，避免空粘贴框误触「生成名单」覆盖现有成员
  editorTab.value = index >= 0 ? 'manual' : 'paste'
  if (index >= 0) {
    const team = form.teams[index]
    teamDraft.name = team.name
    teamDraft.captainIndex = team.members.findIndex((item) => item.captain)
    while (teamDraft.members.length < team.members.length) {
      teamDraft.members.push({ name: '' })
    }
    team.members.forEach((member, memberIndex) => {
      if (!teamDraft.members[memberIndex]) return
      teamDraft.members[memberIndex] = { name: member.name }
    })
  }
  editorVisible.value = true
}

function closeEditor() {
  editorVisible.value = false
  editingIndex.value = -1
}

function addDraftMember() {
  teamDraft.members.push({ name: '' })
}


function fillTestMembers(prefix) {
  const sampleNames = Array.from({ length: 12 }, (_, index) => prefix + String(index + 1).padStart(3, '0'))
  while (teamDraft.members.length < sampleNames.length) {
    addDraftMember()
  }
  teamDraft.members.forEach((member, index) => {
    member.name = sampleNames[index] || ''
  })
  teamDraft.captainIndex = 0
  uni.showToast({ title: '已填入样例' + prefix, icon: 'none' })
}

/**
 * 快速粘贴：整段名单解析为成员并整批替换草稿（照 fillTestMembers 的写入模式），
 * 第一名默认队长；随后切回逐个输入页供检查微调，
 * 人数/队长校验仍由 saveTeam→validateTeam 把关。
 */
function applyQuickPaste() {
  const names = parseTeamPasteNames(quickPasteText.value)
  if (!names.length) {
    uni.showToast({ title: '请先粘贴队员名单', icon: 'none' })
    return
  }
  const tooLongIndex = names.findIndex((name) => name.length > MAX_MEMBER_NAME_LENGTH)
  if (tooLongIndex >= 0) {
    uni.showToast({ title: '第 ' + (tooLongIndex + 1) + ' 名队员姓名过长', icon: 'none' })
    return
  }
  teamDraft.members.splice(0, teamDraft.members.length, ...names.map((name) => ({ name })))
  teamDraft.captainIndex = 0
  editorTab.value = 'manual'
  uni.showToast({ title: '已填入 ' + names.length + ' 名队员', icon: 'none' })
}

function setCaptain(index) {
  if (!teamDraft.members[index].name.trim()) {
    uni.showToast({ title: '请先填写成员姓名', icon: 'none' })
    return
  }
  teamDraft.captainIndex = teamDraft.captainIndex === index ? -1 : index
}

function normalizeTeamDraft() {
  const members = teamDraft.members
    .map((member, index) => ({ name: member.name.trim(), captain: teamDraft.captainIndex === index }))
    .filter((member) => member.name)
  return {
    id: editingIndex.value >= 0 ? form.teams[editingIndex.value].id : 'badminton_team_' + seed.value++,
    name: teamDraft.name.trim(),
    seed: editingIndex.value >= 0 ? (form.teams[editingIndex.value].seed ?? null) : null,
    members,
  }
}

function validateTeam(team) {
  if (!team.name) {
    uni.showToast({ title: '请输入队伍名称', icon: 'none' })
    return false
  }
  if (team.members.length < 2) {
    uni.showToast({ title: '每支队伍至少需要 2 名成员', icon: 'none' })
    return false
  }
  if (isRelayTemplate.value && team.members.length < form.relayMemberCount) {
    uni.showToast({ title: '接力赛每队报名不能少于 ' + form.relayMemberCount + ' 人', icon: 'none' })
    return false
  }
  if (isCustomTemplate.value && team.members.length < 3) {
    uni.showToast({ title: '自定义多项团体赛每队至少需要 3 名成员', icon: 'none' })
    return false
  }
  if (team.members.filter((member) => member.captain).length !== 1) {
    uni.showToast({ title: '请指定 1 名队长', icon: 'none' })
    return false
  }
  return true
}

function saveTeam() {
  const team = normalizeTeamDraft()
  if (!validateTeam(team)) return
  if (editingIndex.value >= 0) form.teams.splice(editingIndex.value, 1, team)
  else form.teams.push(team)
  closeEditor()
}

function removeTeam(index) {
  form.teams.splice(index, 1)
}

function isBlankSeed(raw) {
  return raw === null || raw === undefined || String(raw).trim() === ''
}

function normalizedTeamSeed(team) {
  if (isBlankSeed(team.seed)) return undefined
  const num = Number(team.seed)
  return Number.isInteger(num) && num > 0 ? num : undefined
}

function captainName(team) {
  return team.members.find((item) => item.captain)?.name || '-'
}

function resetRule(rule) {
  rule.bestOf = 3
  rule.gamesToWin = 2
  rule.pointsToWin = 21
  rule.enableDeuce = true
  rule.capPoint = 30
}

function resetForm() {
  form.name = ''
  form.location = ''
  form.players = ''
  form.participantType = 0
  form.teamMatchTemplate = 1
  form.relayMemberCount = 6
  form.teams = []
  form.tournamentType = 0
  form.knockoutSlots = 8
  form.qualifiersPerGroup = 2
  form.roundRobinRounds = 1
  form.rankingTemplate = 'BWF_BADMINTON'
  form.rankingBaseTemplate = 'BADMINTON_COMMON_1'
  form.rankingPriorities = []
  form.thirdPlaceEnabled = false
  allMatchRules().forEach(resetRule)
  form.refereePassword = ''
  form.adminRefereePassword = ''
  divisionsEnabled.value = false
  divisionDrafts.splice(0, divisionDrafts.length)
  activeDivisionId.value = 0
}

/** 组别某一阶段规则的合法性（与后端 applyRule 约束一致） */
function checkDivisionRule(label, stageName, rule) {
  if (!rule) return ''
  if (![1, 3, 5].includes(Number(rule.bestOf))) {
    return label + ' ' + stageName + '规则的总局数必须为 1、3 或 5'
  }
  const points = Number(rule.pointsToWin)
  if (!Number.isInteger(points) || points < 1 || points > 99) {
    return label + ' ' + stageName + '规则的每局分必须是 1 到 99 之间的整数'
  }
  if (rule.enableDeuce) {
    const cap = Number(rule.capPoint)
    if (!Number.isInteger(cap) || cap <= points || cap > 99) {
      return label + ' ' + stageName + '规则的封顶分需大于每局分且不超过 99'
    }
  }
  return ''
}

function validateDivisions() {
  if (divisionDrafts.length < 2) return '多组别模式至少需要 2 个组别'
  if (divisionDrafts.length > 16) return '组别数量最多为16'
  const names = new Set()
  for (let i = 0; i < divisionDrafts.length; i++) {
    const d = divisionDrafts[i]
    const label = d.name.trim() || '组别' + (i + 1)
    if (!d.name.trim()) return '请为' + label + '填写名称'
    if (names.has(d.name.trim())) return '组别名称重复：' + d.name.trim()
    names.add(d.name.trim())
    const parsedDivisionPlayers = parsePlayerEntries(d.playersText, d.entryType === 'doubles' ? 2 : 1)
    if (parsedDivisionPlayers.error) return label + ' ' + parsedDivisionPlayers.error
    const divisionPlayers = parsedDivisionPlayers.entries
    if (divisionPlayers.length < 2) return label + ' 至少需要2个参赛方'
    if (d.tournamentType === 1 && d.knockoutSlots > divisionPlayers.length) {
      return label + ' 淘汰名额不能超过参赛数量'
    }
    if (d.thirdPlaceEnabled) {
      const thirdPlaceCount = d.tournamentType === 1 ? d.knockoutSlots : divisionPlayers.length
      if (thirdPlaceCount < 4) return label + ' 开启季军赛需要至少 4 个参赛单位'
    }
    if (d.tournamentType === 1) {
      const knockoutRuleError = checkDivisionRule(label, '淘汰赛', d.knockoutRule)
      if (knockoutRuleError) return knockoutRuleError
    }
  }
  return ''
}

/** 组别内规则序列化（羽毛球：不含决胜局分） */
function divisionRulePayload(rule) {
  return {
    bestOf: rule.bestOf,
    gamesToWin: rule.gamesToWin,
    pointsToWin: rule.pointsToWin,
    enableDeuce: rule.enableDeuce,
    capPoint: rule.capPoint,
  }
}

/** 组别级分轮规则：小组赛(0,0) + 淘汰赛各轮(1..N)，N 由该组别淘汰名额推导 */
function buildDivisionRoundRules(division) {
  const rounds = Math.max(1, Math.round(Math.log2(Number(division.knockoutSlots || 2))))
  return [
    { stageType: 0, roundNum: 0, rule: divisionRulePayload(division.rule) },
    ...Array.from({ length: rounds }, (_, index) => ({
      stageType: 1,
      roundNum: index + 1,
      rule: divisionRulePayload(division.knockoutRule),
    })),
  ]
}

function buildDivisionsPayload() {
  const sharedRankingTemplate = form.rankingTemplate === 'CUSTOM' ? form.rankingBaseTemplate : form.rankingTemplate
  return {
    sportType: 0,
    participantType: 0,
    teamMatchTemplate: 0,
    name: form.name.trim(),
    location: form.location.trim() || undefined,
    refereePassword: form.refereePassword.trim() || undefined,
    adminRefereePassword: form.adminRefereePassword.trim() || undefined,
    divisions: divisionDrafts.map((d) => {
      const usesRanking = d.tournamentType === 1 || d.tournamentType === 2
      return {
        name: d.name.trim(),
        tournamentType: d.tournamentType,
        knockoutSlots: d.tournamentType === 1 ? d.knockoutSlots : undefined,
        qualifiersPerGroup: d.tournamentType === 1 ? d.qualifiersPerGroup : undefined,
        roundRobinRounds: d.tournamentType === 2 ? d.roundRobinRounds : undefined,
        thirdPlaceEnabled: d.tournamentType !== 2 && d.thirdPlaceEnabled,
        rule: divisionRulePayload(d.rule),
        // 小组+淘汰的组别支持"淘汰阶段单独规则"（对齐单组别页面的分轮规则能力）
        roundRuleEnabled: d.tournamentType === 1,
        roundRules: d.tournamentType === 1 ? buildDivisionRoundRules(d) : undefined,
        rankingTemplate: usesRanking ? sharedRankingTemplate : undefined,
        rankingPriorities: usesRanking && form.rankingTemplate === 'CUSTOM' ? form.rankingPriorities : undefined,
        playerCount: d.entryType === 'doubles' ? 2 : undefined,
        players: parsePlayerEntries(d.playersText, d.entryType === 'doubles' ? 2 : 1).entries,
      }
    }),
  }
}

function showInvalidThirdPlaceModal(count, unit) {
  uni.showModal({
    title: '无法开启季军赛',
    content: `季军赛需要至少 4 个淘汰阶段参赛单位，当前只有 ${count} ${unit}。`,
    showCancel: false,
  })
}

function badmintonRulePayload(rule) {
  return {
    bestOf: isRelayTemplate.value ? 1 : rule.bestOf,
    gamesToWin: isRelayTemplate.value ? 1 : rule.gamesToWin,
    pointsToWin: rule.pointsToWin,
    enableDeuce: isRelayTemplate.value ? false : rule.enableDeuce,
    capPoint: isRelayTemplate.value ? form.relayMemberCount : rule.capPoint,
  }
}

function buildBadmintonRoundRules() {
  const knockoutRounds = Math.max(1, Math.round(Math.log2(Number(form.knockoutSlots || 2))))
  return [
    { stageType: 0, roundNum: 0, rule: badmintonRulePayload(form.groupRule) },
    ...Array.from({ length: knockoutRounds }, (_, index) => ({
      stageType: 1,
      roundNum: index + 1,
      rule: badmintonRulePayload(form.knockoutRule),
    })),
  ]
}

async function createTournament() {
  if (submitting.value) return
  if (!form.name.trim()) {
    uni.showToast({ title: '请输入比赛名称', icon: 'none' })
    return
  }
  const refereePwd = form.refereePassword.trim()
  const adminRefereePwd = form.adminRefereePassword.trim()
  if (refereePwd && !/^\d{8,12}$/.test(refereePwd)) {
    uni.showToast({ title: '裁判密码需为8~12位数字', icon: 'none' })
    return
  }
  if (adminRefereePwd) {
    if (!/^\d{8,12}$/.test(adminRefereePwd)) {
      uni.showToast({ title: '赛务编排密码需为8~12位数字', icon: 'none' })
      return
    }
    if (!refereePwd) {
      uni.showToast({ title: '设置赛务编排密码需同时设置裁判密码', icon: 'none' })
      return
    }
    if (adminRefereePwd === refereePwd) {
      uni.showToast({ title: '赛务编排密码不可与裁判密码相同', icon: 'none' })
      return
    }
  }

  let players = []
  let teams = []
  if (divisionMode.value) {
    const divisionError = validateDivisions()
    if (divisionError) {
      uni.showToast({ title: divisionError, icon: 'none' })
      return
    }
  } else if (isIndividual.value) {
    if (!form.players.trim()) {
      uni.showToast({ title: '请输入参赛选手', icon: 'none' })
      return
    }
    const parsedPlayers = parsePlayerEntries(form.players, form.entryType === 'doubles' ? 2 : 1)
    if (parsedPlayers.error) {
      uni.showToast({ title: parsedPlayers.error, icon: 'none' })
      return
    }
    players = parsedPlayers.entries
    if (players.length < 2) {
      uni.showToast({ title: activeEntryDoubles.value ? '至少需要2组参赛组合' : '至少需要2名选手', icon: 'none' })
      return
    }
  } else {
    teams = form.teams
    if (teams.length < 2) {
      uni.showToast({ title: '至少需要 2 支队伍', icon: 'none' })
      return
    }
    if (isRelayTemplate.value && teams.some((team) => team.members.length < form.relayMemberCount)) {
      uni.showToast({ title: '接力赛每队报名不能少于 ' + form.relayMemberCount + ' 人', icon: 'none' })
      return
    }
    const seenSeeds = new Set()
    for (const team of teams) {
      const seedValue = normalizedTeamSeed(team)
      if (seedValue === undefined && !isBlankSeed(team.seed)) {
        uni.showToast({ title: team.name + ' 的种子序号必须是正整数', icon: 'none' })
        return
      }
      if (seedValue === undefined) continue
      if (seenSeeds.has(seedValue)) {
        uni.showToast({ title: '种子序号 ' + seedValue + ' 重复，请修改', icon: 'none' })
        return
      }
      seenSeeds.add(seedValue)
    }
  }

  if (!divisionMode.value) {
    const count = isIndividual.value ? players.length : teams.length
    if (form.tournamentType === 1 && form.knockoutSlots > count) {
      uni.showToast({ title: '淘汰名额不能超过参赛数量', icon: 'none' })
      return
    }
    if (form.tournamentType === 2 && count < 2) {
      uni.showToast({ title: '循环赛至少需要 2 个参赛单位', icon: 'none' })
      return
    }
    if (form.thirdPlaceEnabled) {
      const thirdPlaceCount = form.tournamentType === 1 ? form.knockoutSlots : count
      if (thirdPlaceCount < 4) {
        showInvalidThirdPlaceModal(thirdPlaceCount, participantUnit.value)
        return
      }
    }
  }

  submitting.value = true
  try {
    await requireProfile()
    const baseRule = form.tournamentType === 1
      ? badmintonRulePayload(form.groupRule)
      : badmintonRulePayload(form.rule)
    const knockoutRule = form.tournamentType === 1
      ? badmintonRulePayload(form.knockoutRule)
      : badmintonRulePayload(form.rule)
    const payload = divisionMode.value
      ? buildDivisionsPayload()
      : {
      sportType: 0,
      participantType: form.participantType,
      teamMatchTemplate: isIndividual.value ? 0 : form.teamMatchTemplate,
      customItems: (isIndividual.value || form.teamMatchTemplate !== 3) ? undefined
        : customItemTypes.value.map((type, idx) => ({ displayOrder: idx + 1, itemType: type })),
      name: form.name.trim(),
      location: form.location.trim() || undefined,
      tournamentType: form.tournamentType,
      knockoutSlots: form.tournamentType === 1 ? form.knockoutSlots : undefined,
      qualifiersPerGroup: form.tournamentType === 1 ? form.qualifiersPerGroup : undefined,
      roundRobinRounds: form.tournamentType === 2 ? form.roundRobinRounds : undefined,
      rankingTemplate: showRankingConfig.value
        ? (form.rankingTemplate === 'CUSTOM' ? form.rankingBaseTemplate : form.rankingTemplate)
        : undefined,
      rankingPriorities: showRankingConfig.value && form.rankingTemplate === 'CUSTOM'
        ? form.rankingPriorities
        : undefined,
      thirdPlaceEnabled: form.tournamentType !== 2 && form.thirdPlaceEnabled,
      roundRuleEnabled: form.tournamentType === 1,
      roundRules: form.tournamentType === 1 ? buildBadmintonRoundRules() : undefined,
      ...(isIndividual.value
        ? { players, playerCount: form.entryType === 'doubles' ? 2 : undefined }
        : {
            teams: teams.map((team) => ({
              name: team.name,
              seed: normalizedTeamSeed(team),
              members: team.members.map((member) => ({ name: member.name, captain: member.captain })),
            })),
          }),
      rule: baseRule,
      thirdPlaceRule: form.thirdPlaceEnabled ? knockoutRule : undefined,
      refereePassword: form.refereePassword.trim() || undefined,
      adminRefereePassword: form.adminRefereePassword.trim() || undefined,
    }
    const res = await request('/api/v1/tournaments', {
      method: 'POST',
      data: payload,
    })
    uni.showToast({ title: '创建成功', icon: 'success' })
    resetForm()
    uni.redirectTo({ url: '/pages/tournament/detail?id=' + res.tournamentId })
  } catch (error) {
    if (error?.message && error.message !== '你取消了资料补全') {
      uni.showToast({ title: error.message, icon: 'none' })
    }
  } finally {
    submitting.value = false
  }
}

onShow(async () => {
  if (!(await guardProfileBeforeAction('请先完善个人资料，再创建比赛'))) {
    navigateBackOrHome()
    return
  }
  consumeCustomRankingResult()
})
</script>

<style scoped>
.division-scroll {
  white-space: nowrap;
  width: 100%;
  margin-bottom: 20rpx;
}
.division-chips {
  display: inline-flex;
  align-items: center;
  gap: 14rpx;
  padding: 2rpx 4rpx;
}
.division-chip {
  display: inline-block;
  padding: 10rpx 26rpx;
  border-radius: 999rpx;
  background: transparent;
  border: 2rpx solid #ff8c00;
  color: #ffb347;
  font-size: 26rpx;
  line-height: 1.4;
  flex-shrink: 0;
  box-sizing: border-box;
}
.division-chip.active {
  background: #ff8c00;
  border: 2rpx solid #ff8c00;
  color: #152231;
  font-weight: 700;
}
.division-chip.add {
  background: transparent;
  border: 2rpx dashed rgba(255, 140, 0, 0.6);
  color: #ffb347;
}
.division-remove-row {
  display: flex;
  justify-content: flex-start;
  margin: 14rpx 0 20rpx;
}
.division-remove {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: #ff7875;
  border: 1rpx solid rgba(255, 120, 117, 0.7);
  background: rgba(255, 120, 117, 0.06);
  border-radius: 10rpx;
  padding: 8rpx 20rpx;
  font-size: 24rpx;
  line-height: 1.4;
}
.division-remove:active {
  background: rgba(255, 120, 117, 0.16);
}
.player-textarea {
  margin-top: 18rpx;
}
.page {
  min-height: 100vh;
  padding: 0 24rpx 160rpx;
  box-sizing: border-box;
  background:
    radial-gradient(circle at top left, rgba(255, 140, 0, 0.18), transparent 34%),
    linear-gradient(180deg, #13202d 0%, #0f1822 100%);
}

.header {
  display: flex;
  align-items: center;
  gap: 18rpx;
  margin-bottom: 24rpx;
}

.back-btn {
  color: #ffb347;
  font-size: 26rpx;
}

.title {
  color: #ffffff;
  font-size: 34rpx;
  font-weight: 700;
}

.form-panel {
  padding: 28rpx;
  border-radius: 24rpx;
  background: rgba(255, 255, 255, 0.06);
}

.input,
.textarea {
  width: 100%;
  box-sizing: border-box;
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
  border-radius: 16rpx;
  font-size: 26rpx;
}

.input {
  height: 84rpx;
  padding: 0 22rpx;
  margin-bottom: 16rpx;
}

.textarea {
  min-height: 280rpx;
  padding: 22rpx;
  margin-top: 22rpx;
}

.section {
  margin-top: 22rpx;
  padding: 22rpx;
  border-radius: 18rpx;
  border: 1rpx solid rgba(255, 140, 0, 0.2);
}

.section-title {
  color: #ffffff;
  font-size: 28rpx;
  font-weight: 700;
  margin-bottom: 16rpx;
}

.ranking-section {
  margin-top: 18rpx;
}

.compact-title {
  font-size: 26rpx;
}

.section-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16rpx;
}

.section-head .section-title {
  margin-bottom: 0;
}

.segment {
  display: flex;
  border: 1rpx solid rgba(255, 140, 0, 0.36);
  border-radius: 14rpx;
  overflow: hidden;
}

.segment.compact {
  width: 240rpx;
}

.segment.entry-type-segment {
  width: 200rpx;
  margin-bottom: 14rpx;
}

.segment.segment-types {
  width: 440rpx;
}

.segment.segment-types .segment-item:first-child,
.segment.segment-types .segment-item:last-child {
  flex: 85;
}

.segment.segment-types .segment-item:nth-child(2) {
  flex: 105;
}

.segment-item {
  flex: 1;
  min-height: 52rpx;
  line-height: 52rpx;
  text-align: center;
  color: rgba(255, 255, 255, 0.68);
  font-size: 24rpx;
  background: rgba(255, 255, 255, 0.05);
  white-space: nowrap;
  padding: 0 6rpx;
  box-sizing: border-box;
}

.segment-item:not(:last-child) {
  border-right: 1rpx solid rgba(255, 140, 0, 0.36);
}

.segment-item.active {
  background: #ff8c00;
  color: #152231;
  font-weight: 700;
}

.rule-row {
  margin-top: 16rpx;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 18rpx;
}

.rule-label,
.rule-subtitle,
.hint,
.section-meta {
  color: rgba(255, 255, 255, 0.64);
  font-size: 24rpx;
}

.rule-subsection {
  margin-top: 18rpx;
  padding-top: 18rpx;
  border-top: 1rpx solid rgba(255, 140, 0, 0.18);
}

.rule-subtitle {
  display: block;
  color: #ffffff;
  font-weight: 600;
  margin-bottom: 16rpx;
}

.hint {
  display: block;
  margin-top: 16rpx;
}

.admin-referee-input {
  margin-top: 16rpx;
}

.stepper {
  display: flex;
  align-items: center;
  gap: 8rpx;
}

.step-btn {
  width: 52rpx;
  height: 52rpx;
  line-height: 52rpx;
  text-align: center;
  border-radius: 10rpx;
  border: 1rpx solid rgba(255, 140, 0, 0.36);
  color: #ffb347;
}

.step-input {
  width: 84rpx;
  height: 52rpx;
  line-height: 52rpx;
  text-align: center;
  border-radius: 10rpx;
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
}

.mini-btn {
  height: 56rpx;
  line-height: 56rpx;
  padding: 0 20rpx;
  border-radius: 12rpx;
  border: 1rpx solid rgba(255, 140, 0, 0.42);
  background: transparent;
  color: #ffb347;
  font-size: 24rpx;
}

.template-list {
  display: flex;
  flex-direction: column;
  gap: 14rpx;
}

.template-card {
  padding: 20rpx 22rpx;
  border-radius: 18rpx;
  border: 1rpx solid rgba(255, 140, 0, 0.22);
  background: rgba(255, 255, 255, 0.05);
}

.template-card.active {
  border-color: rgba(255, 140, 0, 0.68);
  background: rgba(255, 140, 0, 0.12);
}

.template-card.disabled {
  opacity: 0.48;
}

.template-name,
.template-desc {
  display: block;
}

.template-name {
  color: #ffffff;
  font-size: 28rpx;
  font-weight: 700;
}

.template-desc {
  margin-top: 8rpx;
  color: rgba(255, 255, 255, 0.62);
  font-size: 23rpx;
}

.template-items {
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 14rpx;
}

.template-item {
  padding: 8rpx 14rpx;
  border-radius: 999rpx;
  background: rgba(255, 140, 0, 0.18);
  color: #ffb347;
  font-size: 22rpx;
}

.team-list {
  display: flex;
  flex-direction: column;
  gap: 14rpx;
  margin-top: 18rpx;
}

.team-card {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16rpx;
  padding: 20rpx 22rpx;
  border-radius: 18rpx;
  background: rgba(255, 255, 255, 0.05);
}

.team-seed {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8rpx;
  flex-shrink: 0;
  width: 112rpx;
}

.team-seed-label {
  color: rgba(255, 255, 255, 0.55);
  font-size: 20rpx;
}

.team-seed-input {
  box-sizing: border-box;
  width: 100%;
  height: 56rpx;
  padding: 0 10rpx;
  border: 1rpx solid rgba(255, 255, 255, 0.22);
  border-radius: 10rpx;
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
  font-size: 26rpx;
  text-align: center;
}

.team-main {
  flex: 1;
  min-width: 0;
}

.team-name {
  display: block;
  color: #ffffff;
  font-size: 28rpx;
  font-weight: 700;
}

.team-desc {
  display: block;
  margin-top: 6rpx;
  color: rgba(255, 255, 255, 0.62);
  font-size: 23rpx;
}

.team-actions {
  display: flex;
  gap: 16rpx;
  flex-shrink: 0;
}

.team-action {
  color: #ffb347;
  font-size: 24rpx;
}

.team-action.danger {
  color: #ff7a7a;
}

.empty-card {
  margin-top: 18rpx;
  padding: 24rpx;
  border-radius: 16rpx;
  background: rgba(255, 255, 255, 0.05);
}

.empty-title,
.empty-desc {
  display: block;
}

.empty-title {
  color: #ffffff;
  font-size: 26rpx;
  font-weight: 700;
}

.empty-desc {
  margin-top: 8rpx;
  color: rgba(255, 255, 255, 0.62);
  font-size: 23rpx;
}

.submit-btn {
  margin-top: 24rpx;
  height: 90rpx;
  line-height: 90rpx;
  border-radius: 18rpx;
  border: none;
  background: linear-gradient(135deg, #ff9b1a, #ff6d00);
  color: #13202d;
  font-size: 30rpx;
  font-weight: 800;
}

.submit-btn::after,
.mini-btn::after,
.ghost-btn::after,
.primary-btn::after,
.sample-btn::after {
  border: none;
}

.editor-mask {
  position: fixed;
  inset: 0;
  z-index: 30;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  background: rgba(0, 0, 0, 0.58);
}

.editor-panel {
  width: 100%;
  max-height: 90vh;
  padding: 24rpx 24rpx 32rpx;
  box-sizing: border-box;
  border-top-left-radius: 30rpx;
  border-top-right-radius: 30rpx;
  border-top: 1rpx solid rgba(255, 140, 0, 0.35);
  background: linear-gradient(180deg, #23384d 0%, #172636 100%);
}

.editor-header,
.editor-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16rpx;
}

.editor-footer {
  margin-top: 18rpx;
}

.editor-title {
  color: #ffffff;
  font-size: 32rpx;
  font-weight: 800;
}

.editor-close {
  color: rgba(255, 255, 255, 0.58);
  font-size: 40rpx;
  padding: 0 10rpx;
}

.editor-scroll {
  max-height: 66vh;
  margin-top: 18rpx;
}

.editor-mode-segment {
  margin: 16rpx 0;
}

.paste-textarea {
  margin-top: 0;
  min-height: 260rpx;
}

.paste-btn {
  margin-top: 18rpx;
}

.draft-tools {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 12rpx;
  margin-bottom: 16rpx;
}

.sample-btn {
  height: 64rpx;
  line-height: 64rpx;
  padding: 0 24rpx;
  border: none;
  border-radius: 999rpx;
  background: rgba(255, 140, 0, 0.16);
  color: #ffb347;
  font-size: 24rpx;
}

.member-list {
  display: flex;
  flex-direction: column;
  gap: 12rpx;
  padding-bottom: 12rpx;
}

.member-row {
  display: grid;
  grid-template-columns: 48rpx 1fr 110rpx;
  gap: 10rpx;
  align-items: center;
}

.member-no {
  color: rgba(255, 255, 255, 0.55);
  font-size: 22rpx;
  text-align: center;
}

.member-input {
  height: 72rpx;
  box-sizing: border-box;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
  font-size: 24rpx;
  padding: 0 18rpx;
}


.member-toggle {
  height: 72rpx;
  line-height: 72rpx;
  text-align: center;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.06);
  color: rgba(255, 255, 255, 0.72);
  font-size: 22rpx;
}

.member-toggle.active {
  background: rgba(255, 140, 0, 0.18);
  color: #ffb347;
  font-weight: 700;
}

.member-toggle.captain.active {
  background: #ff8c00;
  color: #142130;
}

.footer-bar {
  position: fixed;
  left: 24rpx;
  right: 24rpx;
  bottom: 24rpx;
  display: flex;
  align-items: center;
  gap: 16rpx;
}

.ghost-btn,
.primary-btn {
  flex: 1;
  height: 88rpx;
  line-height: 88rpx;
  border-radius: 18rpx;
  border: none;
  font-size: 28rpx;
}

.ghost-btn {
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
}

.primary-btn {
  background: linear-gradient(135deg, #ff9b1a, #ff6d00);
  color: #13202d;
  font-weight: 800;
}

.custom-item-row {
  display: flex;
  align-items: center;
  padding: 16rpx 0;
  border-bottom: 1rpx solid rgba(255, 255, 255, 0.08);
}
.custom-item-label {
  width: 110rpx;
  font-size: 26rpx;
  color: rgba(255, 255, 255, 0.64);
  flex-shrink: 0;
}
.custom-item-picker {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12rpx 20rpx;
  background: rgba(255, 255, 255, 0.06);
  border: 1rpx solid rgba(255, 255, 255, 0.08);
  border-radius: 10rpx;
  color: #ffffff;
  font-size: 26rpx;
}
.picker-arrow {
  color: rgba(255, 255, 255, 0.45);
  font-size: 24rpx;
}
</style>
