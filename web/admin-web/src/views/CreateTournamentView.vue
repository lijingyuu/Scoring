<template>
  <div class="app-shell">
    <AppHeader :nickname="profile?.nickname || '工作台用户'" @logout="logout" />

    <main class="content create-page">
      <h1>创建比赛</h1>
      <div v-if="draftAvailable" class="draft-bar">
        <span>本机有 24 小时内的草稿，恢复后请重新填写口令。</span>
        <button type="button" class="secondary-action" @click="restoreDraft">恢复草稿</button>
        <button type="button" class="ghost-action" @click="deleteDraft">删除草稿</button>
      </div>
      <p v-if="draftWarning" role="alert" class="error-text">{{ draftWarning }}</p>
      <p v-if="success" role="status" class="success-text">{{ success }}</p>
      <!-- §9-5：未完善资料的新用户在提交时必被后端拒——进入页面就给出引导，避免填完整表单才失败 -->
      <p v-if="profile && !profile.profileCompleted" class="profile-incomplete-banner">
        你的账号还未完善资料：请先打开微信小程序「我的」页设置昵称与头像，完成后再提交创建。
      </p>

      <div class="create-layout" :data-step="mobileStep">
        <div class="create-main">
          <nav class="mobile-step-nav" aria-label="建赛步骤"><button v-for="(name, i) in mobileStepNames" :key="name" type="button" :aria-current="mobileStep === i + 1 ? 'step' : null" @click="goMobileStep(i + 1)">{{ i + 1 }}. {{ name }}</button></nav>
          <section class="form-grid">
            <div ref="basicPanel" class="panel">
              <h2><span class="section-no">01</span>基础信息</h2>
              <div class="field-grid tournament-basic-grid">
                <label class="wide-field">
                  <span>赛事名称 <em aria-hidden="true">*</em></span>
                  <input v-model.trim="form.name" required placeholder="例如 2026 春季赛" />
                </label>
                <label>
                  <span>地点</span>
                  <input v-model.trim="form.location" placeholder="可选" />
                </label>
               <label>
                 <span>运动</span>
                 <select v-model.number="form.sportType" @change="syncSportDefaults">
                    <option :value="0">羽毛球</option>
                    <option :value="1">排球</option>
                  </select>
                </label>
                <label v-if="form.sportType === 0">
                  <span>参赛形式</span>
                  <select v-model.number="form.participantType" @change="syncParticipantDefaults">
                    <option :value="0">个人赛</option>
                    <option :value="1">团体赛</option>
                  </select>
                </label>
                <label v-if="form.sportType === 0 && form.participantType === 0" class="division-toggle-field">
                  <span>组别设置</span>
                  <span class="inline-toggle division-toggle">
                    <input type="checkbox" :checked="divisionsEnabled" @change="toggleDivisionsEnabled" />
                    <span>分设多个组别</span>
                  </span>
                </label>
                <label v-if="isBadmintonTeam">
                  <span>团体模板</span>
                  <select v-model.number="form.teamMatchTemplate" @change="syncTemplateDefaults">
                    <option :value="1">苏迪曼杯 5 项</option>
                    <option :value="2">接力追分赛</option>
                  </select>
                </label>
              </div>
              <details ref="accessPanel" class="access-options">
                <summary>裁判与赛务密码 <span>{{ form.refereePassword || form.adminRefereePassword ? '已填写' : '可选' }}</span></summary>
                <div class="field-grid">
                  <label>
                    <span>裁判密码</span>
                    <input v-model.trim="form.refereePassword" maxlength="16" inputmode="numeric" placeholder="8–12 位数字" />
                    <small>用于现场执裁和记分</small>
                  </label>
                  <label>
                    <span>赛务编排密码</span>
                    <input v-model.trim="form.adminRefereePassword" maxlength="16" inputmode="numeric" placeholder="8–12 位数字，须与裁判密码不同" />
                    <small>用于出线和排签管理，需同时设置裁判密码</small>
                  </label>
                </div>
              </details>
            </div>

            <div v-if="!divisionMode" ref="rulesPanel" class="panel rule-config-panel">
              <h2><span class="section-no">02</span>赛制与规则</h2>
              <div class="field-grid three" :class="{ 'knockout-format': form.tournamentType === 0 }">
                <label class="rule-type-field">
                  <span>赛制</span>
                  <select v-model.number="form.tournamentType">
                    <option :value="0">淘汰赛</option>
                    <option :value="1">小组 + 淘汰</option>
                    <option :value="2">循环赛</option>
                  </select>
                </label>
                <label v-if="form.tournamentType === 0" class="rule-round-field">
                  <span>淘汰轮数</span>
                  <div class="input-with-hint knockout-round-input">
                    <input v-model.number="form.knockoutRounds" type="number" min="1" max="10" />
                    <span class="input-suffix">轮</span>
                    <small>{{ knockoutParticipantRangeText }}</small>
                    <span class="knockout-round-stepper">
                      <button type="button" aria-label="增加淘汰轮数" @click="adjustKnockoutRounds(1)">▲</button>
                      <button type="button" aria-label="减少淘汰轮数" @click="adjustKnockoutRounds(-1)">▼</button>
                    </span>
                  </div>
                </label>
                <label v-if="form.tournamentType === 0 && !divisionMode" class="manual-draw-toggle-field">
                  <span>手写签表</span>
                  <span class="inline-toggle">
                    <input
                      type="checkbox"
                      :checked="manualDrawEnabled"
                      :disabled="!canEnableManualDraw"
                      @change="toggleManualDraw"
                    />
                    <span>手动安排签位</span>
                  </span>
                  <small v-if="manualDrawUnavailableReason" class="muted">{{ manualDrawUnavailableReason }}</small>
                </label>
                <label v-if="form.tournamentType === 1 && !divisionMode" class="manual-groups-toggle-field">
                  <span>手写分组</span>
                  <span class="inline-toggle">
                    <input
                      type="checkbox"
                      :checked="manualGroupsEnabled"
                      :disabled="!canEnableManualGroups"
                      @change="toggleManualGroups"
                    />
                    <span>手动安排分组</span>
                  </span>
                  <small v-if="manualGroupsUnavailableReason" class="muted">{{ manualGroupsUnavailableReason }}</small>
                </label>
                <label v-if="form.tournamentType === 1">
                  <span>淘汰名额</span>
                  <select v-model.number="form.knockoutSlots">
                    <option :value="4">4</option>
                    <option :value="8">8</option>
                    <option :value="16">16</option>
                  </select>
                </label>
                <label v-if="form.tournamentType === 1">
                  <span>每组出线</span>
                  <select v-model.number="form.qualifiersPerGroup">
                    <option :value="1">1</option>
                    <option :value="2">2</option>
                    <option :value="4">4</option>
                  </select>
                  <small v-if="Number(form.qualifiersPerGroup) > 2 && divisionGroupCount(form) !== 1" class="error-text">每组出线超过2名当前仅支持单组(大循环)赛制</small>
                </label>
                <label v-if="form.tournamentType === 2">
                  <span>循环轮次</span>
                  <select v-model.number="form.roundRobinRounds">
                    <option :value="1">单循环</option>
                    <option :value="2">双循环</option>
                  </select>
                </label>
                <label v-if="form.tournamentType !== 2">
                  <span>季军赛</span>
                  <select v-model="form.thirdPlaceEnabled" :disabled="!canEnableThirdPlace">
                    <option :value="false">不需要</option>
                    <option :value="true">需要</option>
                  </select>
                  <small v-if="!canEnableThirdPlace">淘汰阶段至少 4 个参赛方</small>
                </label>
              </div>

              <div v-if="showRankingConfig" class="ranking-template-panel">
                <label>
                  <span>小组赛排名规则</span>
                  <select v-model="form.rankingTemplate">
                    <option
                      v-for="option in rankingTemplateOptions"
                      :key="option.value"
                      :value="option.value"
                    >
                      {{ option.name }}
                    </option>
                  </select>
                </label>
                <p>{{ selectedRankingTemplateDesc }}</p>
              </div>

              <div class="field-grid four base-rule-grid" :class="{ 'is-overridden': baseRuleOverridden }">
                <label>
                  <span>局数</span>
                  <select v-model.number="form.rule.bestOf" :disabled="isRelay || baseRuleOverridden" @change="setBestOf(form.rule, form.rule.bestOf)">
                    <option :value="1">一局</option>
                    <option :value="3">三局两胜</option>
                    <option :value="5">五局三胜</option>
                  </select>
                </label>
                <label>
                  <span>{{ isRelay ? '分段基准分' : '基础胜分' }}</span>
                  <input v-model.number="form.rule.pointsToWin" type="number" min="1" :disabled="baseRuleOverridden" />
                </label>
                <label>
                  <span>追分</span>
                  <select v-model="form.rule.enableDeuce" :disabled="isRelay || baseRuleOverridden">
                    <option :value="true">开启</option>
                    <option :value="false">关闭</option>
                  </select>
                </label>
                <label class="rule-cap-field">
                  <span>{{ isRelay ? '轮转人数' : '封顶分' }}</span>
                  <input v-model.number="form.rule.capPoint" type="number" min="1" :disabled="baseRuleOverridden" />
                </label>
                <label v-if="isVolleyball">
                  <span>决胜局胜分</span>
                  <input v-model.number="form.rule.decidingPointsToWin" type="number" min="1" :disabled="baseRuleOverridden" />
                </label>
                <!-- V32 打满三局：对齐小程序，仅排球三局两胜时显示；分段规则接管时随基础规则一并禁用 -->
                <label v-if="isVolleyball && Number(form.rule.bestOf) === 3">
                  <span>打满三局</span>
                  <select v-model="form.rule.forceFullGames" :disabled="baseRuleOverridden">
                    <option :value="false">关闭</option>
                    <option :value="true">开启</option>
                  </select>
                  <small>开启后打满三局按胜局定胜负；排名积分 3:0=3 分/负 0，2:1=2 分/负 1</small>
                </label>
              </div>

              <div v-if="supportsRoundRules" class="round-rule-panel">
                <label class="inline-toggle">
                  <input v-model="form.roundRuleEnabled" type="checkbox" @change="syncRoundRules" />
                  <span>启用分段规则设计</span>
                </label>
                <div v-if="form.roundRuleEnabled" class="round-rule-entry">
                  <button class="secondary-action small" type="button" @click="openRoundRuleDrawer">
                    设计分段规则
                  </button>
                  <div class="round-rule-summary">
                    <span v-for="segment in activeRoundRuleSegments" :key="segment.id">
                      {{ segment.name || '未命名赛段' }}：{{ formatSegmentScopeList(segment, roundRuleScopes) }}
                    </span>
                  </div>
                </div>
              </div>
            </div>
          </section>

          <section v-if="divisionMode" ref="divisionsPanel" class="panel divisions-panel">
            <div class="panel-head">
              <h2><span class="section-no">02</span>组别设置</h2>
              <span class="muted">{{ divisionDrafts.length }} 个组别</span>
            </div>
            <div class="division-tabs" role="group" aria-label="选择组别">
              <button
                v-for="(d, dIndex) in divisionDrafts"
                :key="d.localId"
                type="button"
                class="ghost-action small division-tab"
                :aria-pressed="d.localId === activeDivisionLocalId"
                :class="{ active: d.localId === activeDivisionLocalId, 'has-problem': divisionProblemIds.has(d.localId) }"
                @click="selectDivisionTab(d.localId)"
              >
                {{ d.name || `组别 ${dIndex + 1}` }} · {{ countDivisionPlayers(d.playersText) }} 人
              </button>
              <button
                class="ghost-action small division-tab-add"
                type="button"
                :disabled="divisionDrafts.length >= 16"
                @click="addDivisionDraft"
              >
                ＋ 添加组别
              </button>
            </div>
            <div v-if="activeDraft" ref="divisionPanelRef">
              <DivisionFormPanel
                :key="activeDraft.localId"
                :draft="activeDraft"
                :index="activeDivisionIndex + 1"
                :can-remove="divisionDrafts.length > 2"
                @remove="removeDivisionDraft(activeDraft.localId)"
                @notify="(message) => { modalError = message }"
              />
            </div>
          </section>

          <section v-if="isIndividual && !divisionMode" ref="rosterPanel" class="panel player-paste-panel">
            <div class="panel-head">
              <h2><span class="section-no">03</span>选手名单</h2>
              <span class="muted">已录入 {{ participantCount }} 人</span>
            </div>
            <textarea
              v-model="playerPaste"
              aria-label="粘贴选手名单"
              class="player-paste-input"
              placeholder="1 张三&#10;2 李四&#10;王五"
            ></textarea>
            <div class="player-paste-actions">
              <small>每行一名选手，种子序号可省略。{{ players.length ? '重新生成会替换当前名单。' : '' }}</small>
              <button class="secondary-action" :disabled="!playerPaste.trim()" @click="applyPlayersPaste">{{ players.length ? '重新生成名单' : '生成选手列表' }}</button>
            </div>
          </section>

          <section v-else-if="!divisionMode" ref="rosterPanel" class="panel team-paste-panel">
            <div class="panel-head">
              <h2><span class="section-no">03</span>参赛队伍</h2>
              <span class="muted">已添加 {{ teams.length }} 队</span>
            </div>
            <div class="quick-team-form">
              <label>
                <span>队名</span>
                <input v-model.trim="quickTeamName" placeholder="例如 一队" />
              </label>
              <label>
                <span>队员名单</span>
                <textarea
                  v-model="teamPaste"
                  :placeholder="isVolleyball ? '每行一名队员，格式：姓名 号码；第一名默认队长' : '每行一名队员，第一名默认队长'"
                ></textarea>
              </label>
              <div class="team-paste-actions">
                <small>首位队员默认为队长，可在队伍详情中更改。</small>
                <button class="secondary-action" @click="quickAddTeam">添加队伍</button>
              </div>
            </div>

            <div v-if="teams.length" class="team-list-block">
              <div class="panel-head">
                <h3>队伍列表</h3>
                <span class="muted">{{ teams.length }} 队</span>
              </div>
              <div class="team-list">
                <div class="team-list-item team-list-header">
                  <span>种子序号</span>
                  <span>队名</span>
                  <span></span>
                </div>
                <div
                  v-for="team in teams"
                  :key="team.id"
                  class="team-list-item with-seed"
                  :class="{ active: selectedTeamId === team.id }"
                  @click="selectTeam(team.id)"
                >
                  <label class="team-seed-cell" title="种子序号" @click.stop>
                    <input v-model.number="team.seed" class="team-seed-input" type="number" min="1" placeholder="-" />
                  </label>
                  <button class="team-name-cell" type="button" :aria-pressed="selectedTeamId === team.id">{{ team.name }}</button>
                  <button class="text-action danger" type="button" @click.stop="requestDeleteTeam(team.id)">移除队伍</button>
                </div>
              </div>
            </div>
          </section>

          <section v-if="manualDrawEnabled" ref="manualDrawPanel" class="panel manual-draw-panel" :class="{ 'manual-panel-flash': manualPanelFlash }">
            <div class="panel-head">
              <h2><span class="section-no">04</span>手写签表</h2>
              <span class="muted">
                容量 {{ manualCapacity }} 个签位 · {{ manualParticipantCount }} 个参赛单位
              </span>
            </div>
            <p class="muted">
              同一场比赛不能双方轮空。更改名单后，请重新核对受影响的签位。
            </p>
            <p v-if="!manualDrawValidation.ok" class="error-text">{{ manualDrawValidation.message }}</p>
            <DrawSlotEditor v-model="manualSlots" :roster="manualRoster" :flash-match="editorFlashMatch" :flash-nonce="editorFlashNonce" />
          </section>

          <section
            v-if="manualGroupsEnabled"
            ref="manualGroupsPanel"
            class="panel manual-draw-panel manual-groups-panel"
            :class="{ 'manual-panel-flash': manualGroupsPanelFlash }"
          >
            <div class="panel-head">
              <h2><span class="section-no">04</span>手写分组</h2>
              <span class="muted">
                {{ manualGroupCount }} 个小组 · {{ manualParticipantCount }} 个参赛单位 · 每组至少 {{ manualMinPerGroup }} 人
              </span>
            </div>
            <p class="muted">
              {{ form.knockoutSlots }} 个淘汰名额，每组出线 {{ form.qualifiersPerGroup }} 名。各组人数可不同。
            </p>
            <p v-if="!groupCountValid" class="error-text">淘汰名额需能被每组出线整除，请先调整上方「淘汰名额 / 每组出线」。</p>
            <p v-else-if="!manualGroupsValidation.ok" class="error-text">{{ manualGroupsValidation.message }}</p>
            <GroupAssignmentEditor
              v-if="groupCountValid"
              v-model="manualGroups"
              :roster="manualRoster"
              :group-count="manualGroupCount"
              :min-per-group="manualMinPerGroup"
            />
          </section>

        </div>

        <aside class="creation-rail">
          <section class="panel creation-overview">
            <h2>赛事概览</h2>
            <strong class="mobile-summary">{{ form.name }} · {{ form.location || '未填地点' }}</strong>
            <p class="mobile-summary" v-if="!divisionMode">{{ form.rule.bestOf }} 局制 · 每局 {{ form.rule.pointsToWin }} 分</p>
            <p class="mobile-summary" v-for="d in divisionMode ? divisionDrafts : []" :key="d.localId">{{ d.name }} · {{ countDivisionPlayers(d.playersText) }} 人</p>
            <nav aria-label="跳转到创建比赛的对应区域">
              <button type="button" @click="jumpTo(basicPanel)">
                <span>基础信息</span><strong>{{ isVolleyball ? '排球团体赛' : isIndividual ? '羽毛球个人赛' : '羽毛球团体赛' }}</strong>
              </button>
              <button v-if="divisionMode" type="button" @click="jumpTo(divisionsPanel)">
                <span>组别设置</span><strong>{{ divisionDrafts.length }} 组 · {{ divisionEntries }} 人次</strong>
              </button>
              <template v-else>
                <button type="button" @click="jumpTo(rulesPanel)">
                  <span>赛制与规则</span><strong>{{ formatSummary }}</strong>
                </button>
                <button type="button" @click="jumpTo(rosterPanel)">
                  <span>参赛名单</span><strong>{{ participantCount }} {{ isIndividual ? '人' : '队' }}</strong>
                </button>
                <button v-if="manualDrawEnabled" type="button" @click="scrollToManualPanel">
                  <span>手写签表</span><strong>{{ manualDrawValidation.ok ? '已完成' : '未完成' }}</strong>
                </button>
                <button v-if="manualGroupsEnabled" type="button" @click="scrollToManualGroupsPanel">
                  <span>手写分组</span><strong>{{ manualGroupsValidation.ok ? '已完成' : '未完成' }}</strong>
                </button>
              </template>
            </nav>
            <p v-if="rosterHint" class="roster-hint" role="status">{{ rosterHint }}</p>
            <button class="primary-action match-submit-action" :disabled="submitting || !!success" @click="onSubmitClick">
              {{ success ? '已创建' : submitting ? '创建中…' : '生成比赛' }}
            </button>
          </section>
          <section v-if="showTeamSidePanel" class="panel team-detail-panel">
            <div class="team-detail-head">
              <div v-if="editingTeamName" class="team-name-editor">
                <input v-model.trim="teamNameDraft" placeholder="队伍名称" @keyup.enter="confirmTeamNameEdit" />
                <button class="ghost-action small" type="button" @click="confirmTeamNameEdit">确定</button>
              </div>
              <div v-else class="team-title-line">
                <h2>{{ selectedTeam.name }}</h2>
              </div>
              <div class="team-title-actions">
                <button class="tiny-text-action" type="button" @click="startTeamNameEdit">编辑队名</button>
                <button v-if="!changingCaptain" class="tiny-text-action" type="button" @click="startCaptainChange">更改队长</button>
              </div>
            </div>
            <div class="editable-list compact-list team-member-table" :class="{ 'has-jersey': isVolleyball }">
              <div class="row header team-row">
                <span>姓名</span>
                <span v-if="isVolleyball">号码</span>
              </div>
              <div v-for="(member, memberIndex) in selectedTeam.members" :key="memberIndex" class="row team-row">
                <div class="name-cell">
                  <input v-model.trim="member.name" placeholder="成员姓名" />
                  <span v-if="isCaptainMember(selectedTeam, memberIndex)" class="captain-badge">队长</span>
                  <button
                    v-if="changingCaptain"
                    class="captain-select"
                    :class="{ selected: captainCandidateIndex === memberIndex }"
                    type="button"
                    aria-label="选择队长"
                    :disabled="!member.name"
                    @click="captainCandidateIndex = memberIndex"
                  ></button>
                  <button v-else class="icon-remove" type="button" aria-label="删除成员" @click="deleteMember(selectedTeam, memberIndex)"></button>
                </div>
                <input v-if="isVolleyball" v-model.number="member.jerseyNumber" class="jersey-input" type="number" min="1" placeholder="-" />
              </div>
            </div>
            <div class="team-detail-actions">
              <button class="ghost-action small" @click="addTeamMember(selectedTeam)">添加成员</button>
              <button
                v-if="changingCaptain"
                class="secondary-action small"
                type="button"
                :disabled="captainCandidateIndex < 0"
                @click="confirmCaptainChange"
              >
                确定
              </button>
            </div>
          </section>
          <section v-if="showPlayerSidePanel" class="panel player-list-panel">
            <div class="panel-head">
              <h2>选手名单</h2>
              <span class="muted">{{ participantCount }} 人</span>
            </div>
            <div class="editable-list player-table">
              <div class="row header"><span>种子</span><span>姓名</span></div>
              <div v-for="(player, index) in players" :key="index" class="row">
                <input v-model.number="player.seed" type="number" :aria-label="`第 ${index+1} 位种子序号`" placeholder="-" />
                <div class="name-cell">
                  <input v-model.trim="player.name" placeholder="选手姓名" />
                  <button class="icon-remove" type="button" aria-label="删除选手" @click="players.splice(index, 1)"></button>
                </div>
              </div>
            </div>
            <button class="ghost-action small" @click="players.push({ name: '', seed: null })">添加选手</button>
          </section>
        </aside>
      </div>
      <div class="mobile-actions">
        <button v-if="mobileStep > 1" class="ghost-action" @click="goMobileStep(mobileStep - 1)">上一步</button>
        <button v-if="mobileStep < 4" class="primary-action" @click="goMobileStep(mobileStep + 1)">下一步 · {{ mobileStepNames[mobileStep] }}</button>
        <button v-else class="primary-action" :disabled="submitting || !!success" @click="onSubmitClick">{{ submitting ? '正在创建…' : '确认创建比赛' }}</button>
      </div>
    </main>

    <div v-if="modalError" class="modal-overlay" @click.self="dismissModalError">
      <section class="message-modal" role="alertdialog" aria-labelledby="creation-error">
        <h2 id="creation-error">请检查赛事信息</h2>
        <p>{{ modalError }}</p>
        <div class="message-modal-actions">
          <button v-if="modalErrorDivisionId" class="ghost-action" type="button" @click="jumpToModalErrorDivision">去处理</button>
          <button v-else-if="errorPanel" class="ghost-action" type="button" @click="jumpToError">去处理</button>
          <button class="secondary-action" type="button" @click="dismissModalError">知道了</button>
        </div>
      </section>
    </div>

    <div v-if="manualDrawProblemsOpen" class="modal-overlay" @click.self="manualDrawProblemsOpen = false">
      <section class="message-modal">
        <h2>签表还没填完</h2>
        <p v-for="line in manualDrawProblemLines" :key="line">{{ line }}</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" @click="manualDrawProblemsOpen = false">继续填写</button>
          <button class="secondary-action" type="button" @click="jumpToDrawProblem">去处理</button>
        </div>
      </section>
    </div>

    <div v-if="manualGroupsProblemsOpen" class="modal-overlay" @click.self="manualGroupsProblemsOpen = false">
      <section class="message-modal">
        <h2>分组还没完成</h2>
        <p v-for="line in manualGroupProblemLines" :key="line">{{ line }}</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" @click="manualGroupsProblemsOpen = false">继续调整</button>
          <button class="secondary-action" type="button" @click="jumpToGroupProblem">去处理</button>
        </div>
      </section>
    </div>

    <div v-if="divisionManualProblemsOpen" class="modal-overlay" @click.self="divisionManualProblemsOpen = false">
      <section class="message-modal">
        <h2>手写安排还没完成</h2>
        <p v-for="line in divisionManualProblemLines" :key="line">{{ line }}</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" @click="divisionManualProblemsOpen = false">继续填写</button>
          <button class="secondary-action" type="button" @click="jumpToDivisionManualProblem">去处理</button>
        </div>
      </section>
    </div>

    <div v-if="pendingDisableManualDraw" class="modal-overlay" @click.self="pendingDisableManualDraw = false">
      <section class="message-modal">
        <h2>关闭手写签表</h2>
        <p>已安排的签位会保留，重新开启后可继续编辑；若之后修改赛制或名单，已安排内容可能需要重新调整。确定关闭吗？</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" @click="pendingDisableManualDraw = false">取消</button>
          <button class="secondary-action" type="button" @click="confirmDisableManualDraw">确定关闭</button>
        </div>
      </section>
    </div>

    <div v-if="pendingDisableManualGroups" class="modal-overlay" @click.self="pendingDisableManualGroups = false">
      <section class="message-modal">
        <h2>关闭手写分组</h2>
        <p>已安排的小组名单会保留，重新开启后可继续编辑；若之后修改赛制或名单，已安排内容可能需要重新调整。确定关闭吗？</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" @click="pendingDisableManualGroups = false">取消</button>
          <button class="secondary-action" type="button" @click="confirmDisableManualGroups">确定关闭</button>
        </div>
      </section>
    </div>

    <div v-if="pendingDeleteTeam" class="modal-overlay" @click.self="pendingDeleteTeamId = ''">
      <section class="message-modal">
        <h2>移除队伍</h2>
        <p>确定移除「{{ pendingDeleteTeam.name }}」队吗？</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" @click="pendingDeleteTeamId = ''">取消</button>
          <button class="secondary-action" type="button" @click="confirmDeleteTeam">确定</button>
        </div>
      </section>
    </div>


    <RoundRuleDrawer
      :open="roundRuleDrawerOpen"
      :scopes="roundRuleScopes"
      :segments="form.roundRuleSegments"
      :hint="roundRuleDrawerHint"
      :allow-best-of-one="!isVolleyball"
      :show-deciding-points="isVolleyball"
      :create-default-rule="createRule"
      @update:segments="form.roundRuleSegments = $event"
      @confirm="confirmRoundRuleSegments"
      @close="closeRoundRuleDrawer"
    />
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { clearToken, createTournament, fetchMe } from '../services/api'
import DrawSlotEditor from '../components/DrawSlotEditor.vue'
import RoundRuleDrawer from '../components/RoundRuleDrawer.vue'
import {
  buildRoundRuleScopes,
  findSegmentRuleForScope,
  nextRoundRuleSegmentId,
  flattenSegments,
  formatSegmentScopeList,
  roundRuleScopeKey,
  validateSegmentCoverage,
} from '../utils/roundRules'
import AppHeader from '../components/AppHeader.vue'
import GroupAssignmentEditor from '../components/GroupAssignmentEditor.vue'
import DivisionFormPanel from '../components/DivisionFormPanel.vue'
import {
  DRAW_SLOT_EMPTY,
  MAX_DRAW_SLOTS,
  drawCapacityFor,
  validateDrawSlots,
} from '../utils/drawSlots'
import {
  assignStableKeys,
  divisionDrawCapacity,
  divisionDrawUnavailableReason,
  divisionGroupCount,
  divisionGroupsUnavailableReason,
  divisionMinPerGroup,
  divisionRosterItems,
  divisionRosterKeys,
  divisionRoundRuleScopes,
  parseDivisionPlayers,
  validateDivisionGroups,
} from '../utils/divisionForm'

const router = useRouter()
const submitting = ref(false)
const mobileStep = ref(1)
const mobileStepNames = ['基础', '规则', '名单', '确认']
const draftAvailable = ref(false)
const success = ref('')
const modalError = ref('')
const basicPanel = ref(null)
const accessPanel = ref(null)
const rulesPanel = ref(null)
const rosterPanel = ref(null)
const divisionsPanel = ref(null)
const errorPanel = ref(null)
const profile = ref(null)
const playerPaste = ref('')
const lastGeneratedPaste = ref('')
const playerListVisible = ref(false)
const quickTeamName = ref('')
const teamPaste = ref('')
const selectedTeamId = ref('')
const editingTeamName = ref(false)
const teamNameDraft = ref('')
const changingCaptain = ref(false)
const captainCandidateIndex = ref(-1)
const pendingDeleteTeamId = ref('')
const roundRuleDrawerOpen = ref(false)
const players = reactive([])
const teams = reactive([])
let nextTeamId = 1

const form = reactive({
  name: '',
  location: '',
  sportType: 0,
  participantType: 0,
  teamMatchTemplate: 1,
  tournamentType: 0,
  knockoutRounds: 3,
  knockoutSlots: 8,
  qualifiersPerGroup: 2,
  roundRobinRounds: 1,
  rankingTemplate: 'BWF_BADMINTON',
  rankingPriorities: [],
  thirdPlaceEnabled: false,
  roundRuleEnabled: false,
  roundRules: [],
  roundRuleSegments: [],
  refereePassword: '',
  adminRefereePassword: '',
  rule: {
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    decidingPointsToWin: null,
    enableDeuce: true,
    capPoint: 30,
    forceFullGames: false,
  },
})

const divisionsEnabled = ref(false)
const divisionDrafts = reactive([])
let nextDivisionLocalId = 1

// 多组别手写校验/提交拦截的状态
const divisionPanelRef = ref(null)
const divisionProblemIds = ref(new Set())
const divisionManualProblemsOpen = ref(false)
const divisionManualProblemLines = ref([])
const firstProblemDivisionLocalId = ref(null)
/** validate() 失败时若归属于某个组别，记录其 localId 供“去处理”跳转 */
const lastErrorDivisionLocalId = ref(null)
const modalErrorDivisionId = ref(null)

// 组别标签页：当前激活组别的 localId。切 tab 只切换视图，草稿数据常驻内存不丢失
const activeDivisionLocalId = ref(null)
const activeDraft = computed(() => divisionDrafts.find((d) => d.localId === activeDivisionLocalId.value) || null)
const activeDivisionIndex = computed(() => divisionDrafts.findIndex((d) => d.localId === activeDivisionLocalId.value))

watch(
  () => divisionDrafts.map((d) => d.localId).join(','),
  () => {
    if (!divisionDrafts.some((d) => d.localId === activeDivisionLocalId.value)) {
      activeDivisionLocalId.value = divisionDrafts[0]?.localId ?? null
    }
    // 组别被删除后，同步清掉指向已删除组别的问题圆点
    if (divisionProblemIds.value.size) {
      divisionProblemIds.value = new Set(
        divisionDrafts.filter((d) => divisionProblemIds.value.has(d.localId)).map((d) => d.localId),
      )
    }
  },
)

function selectDivisionTab(localId) {
  activeDivisionLocalId.value = localId
}

function createDivisionDraft() {
  return {
    localId: nextDivisionLocalId++,
    name: '',
    playersText: '',
    tournamentType: 0,
    knockoutRounds: 3,
    knockoutSlots: 8,
    qualifiersPerGroup: 2,
    roundRobinRounds: 1,
    rule: {
      bestOf: 3,
      gamesToWin: 2,
      pointsToWin: 21,
      enableDeuce: true,
      capPoint: 30,
    },
    // 小组+淘汰赛制的组别：淘汰阶段规则单独配置（对齐单组别页面的分轮规则能力）
    knockoutRule: {
      bestOf: 3,
      gamesToWin: 2,
      pointsToWin: 21,
      enableDeuce: true,
      capPoint: 30,
    },
    thirdPlaceEnabled: false,
    // 排名配置随组别独立（对齐单组别页面的排名模板能力）
    rankingTemplate: 'BWF_BADMINTON',
    // 手写签表（type0）/手写分组（type1）状态：签位元素 = '' 未选择 | null 轮空 | 名单下标字符串
    manualDrawEnabled: false,
    manualSlots: [],
    manualGroupsEnabled: false,
    manualGroups: [],
  }
}

function addDivisionDraft() {
  const draft = createDivisionDraft()
  divisionDrafts.push(draft)
  activeDivisionLocalId.value = draft.localId
}

function removeDivisionDraft(localId) {
  const index = divisionDrafts.findIndex((d) => d.localId === localId)
  if (index < 0) return
  divisionDrafts.splice(index, 1)
  // 删除的是当前激活组别时，切到相邻组别（优先同位置，末尾则前移）
  if (activeDivisionLocalId.value === localId) {
    const next = divisionDrafts[Math.min(index, divisionDrafts.length - 1)]
    activeDivisionLocalId.value = next?.localId ?? null
  }
}

function toggleDivisionsEnabled() {
  divisionsEnabled.value = !divisionsEnabled.value
  if (divisionsEnabled.value && divisionDrafts.length === 0) {
    divisionDrafts.push(createDivisionDraft())
    divisionDrafts.push(createDivisionDraft())
  }
}

function countDivisionPlayers(text) {
  return parseDivisionPlayers(text).length
}

/** 组别某一阶段规则的合法性（与后端 applyRule 约束一致） */
function checkDivisionRule(label, stageName, rule) {
  if (!rule) return ''
  if (![1, 3, 5].includes(Number(rule.bestOf))) {
    return `${label}${stageName}规则的总局数必须为1、3或5`
  }
  const points = Number(rule.pointsToWin)
  if (!Number.isInteger(points) || points < 1 || points > 99) {
    return `${label}${stageName}规则的每局分必须是1到99之间的整数`
  }
  if (rule.enableDeuce) {
    const cap = Number(rule.capPoint)
    if (!Number.isInteger(cap) || cap <= points || cap > 99) {
      return `${label}${stageName}规则的封顶分需大于每局分且不超过99`
    }
  }
  return ''
}

/** 组别内规则序列化（多组别仅支持羽毛球，不含决胜局分） */
function divisionRulePayload(rule) {
  return {
    bestOf: Number(rule.bestOf),
    gamesToWin: Math.floor(Number(rule.bestOf) / 2) + 1,
    pointsToWin: Number(rule.pointsToWin),
    enableDeuce: rule.enableDeuce,
    capPoint: Number(rule.capPoint),
  }
}

/** 组别级分轮规则：小组赛(0,0) + 淘汰赛各轮(1..N)，N 由该组别淘汰名额推导 */
function buildDivisionRoundRules(d) {
  const rounds = Math.max(1, Math.round(Math.log2(Number(d.knockoutSlots || 2))))
  return [
    { stageType: 0, roundNum: 0, rule: divisionRulePayload(d.rule) },
    ...Array.from({ length: rounds }, (_, index) => ({
      stageType: 1,
      roundNum: index + 1,
      rule: divisionRulePayload(d.knockoutRule),
    })),
  ]
}

/**
 * 组别分段规则的 payload 字段：启用→按赛段扁平化；关闭→type1 维持既有统一形态，type0 不发
 * （roundRuleEnabled=false 时后端忽略 roundRules，故关闭+type0 形态下不发任何 roundRule 字段）。
 */
function divisionRoundRuleFields(d) {
  if (d.roundRuleEnabled) {
    return {
      roundRuleEnabled: true,
      roundRules: flattenSegments(d.roundRuleSegments, divisionRoundRuleScopes(d)).map((item) => ({
        stageType: item.stageType,
        roundNum: item.roundNum,
        rule: divisionRulePayload(item.rule),
      })),
    }
  }
  if (d.tournamentType === 1) {
    return { roundRuleEnabled: true, roundRules: buildDivisionRoundRules(d) }
  }
  return { roundRuleEnabled: false }
}

/** 季军赛规则取值：分段启用时取决赛段规则，否则取组别基础规则（缺省时后端亦回退基础规则） */
function finalDivisionThirdPlaceRule(d) {
  if (!d.roundRuleEnabled) return d.rule
  const scopes = divisionRoundRuleScopes(d)
  const finalScope = scopes[scopes.length - 1]
  if (!finalScope) return d.rule
  return findSegmentRuleForScope(d.roundRuleSegments, scopes, finalScope.key) || d.rule
}


const divisionMode = computed(() => divisionsEnabled.value && isIndividual.value && !isVolleyball.value)


const isVolleyball = computed(() => form.sportType === 1)
const isIndividual = computed(() => form.sportType === 0 && form.participantType === 0)
const isBadmintonTeam = computed(() => form.sportType === 0 && form.participantType === 1)
const isRelay = computed(() => isBadmintonTeam.value && form.teamMatchTemplate === 2)
 // 分轮规则仅对"小组赛+淘汰赛"且非接力赛生效（组别模式下由各组别的淘汰赛规则承担，见 divisions payload）
 const supportsRoundRules = computed(() => form.tournamentType !== 2 && !isRelay.value)
const baseRuleOverridden = computed(() => form.roundRuleEnabled && supportsRoundRules.value)
const showPlayerSidePanel = computed(() => isIndividual.value && !divisionMode.value && playerListVisible.value)
const selectedTeam = computed(() => teams.find((team) => team.id === selectedTeamId.value) || null)
const showTeamSidePanel = computed(() => !isIndividual.value && !!selectedTeam.value)
const pendingDeleteTeam = computed(() => teams.find((team) => team.id === pendingDeleteTeamId.value) || null)
const participantCount = computed(() => (isIndividual.value ? players.filter((player) => player.name).length : teams.length))
const divisionEntries = computed(() => divisionDrafts.reduce((sum, d) => sum + countDivisionPlayers(d.playersText), 0))
const formatSummary = computed(() => {
  if (form.tournamentType === 1) return '小组 + 淘汰'
  if (form.tournamentType === 2) return form.roundRobinRounds === 2 ? '双循环' : '单循环'
  return form.knockoutRounds ? `淘汰赛 · ${form.knockoutRounds} 轮` : '淘汰赛'
})
const rosterHint = computed(() => {
  if (divisionMode.value) return ''
  if (isIndividual.value && playerPaste.value.trim() && playerPaste.value !== lastGeneratedPaste.value) {
    return players.length ? '粘贴内容已更改，重新生成后才会更新名单。' : '请点击「生成选手列表」录入名单。'
  }
  if (!isIndividual.value && (quickTeamName.value || teamPaste.value.trim())) return '正在填写的队伍尚未添加。'
  if (participantCount.value >= 2) return validateKnockoutRounds(participantCount.value)
  return ''
})

async function jumpTo(panel) {
  if (phone()) {
    mobileStep.value = panel === basicPanel.value || panel === accessPanel.value ? 1 : panel === rulesPanel.value ? 2 : 3
    await nextTick()
  }
  if (!panel) return
  if (panel === accessPanel.value) panel.open = true
  panel.scrollIntoView({ block: 'start', behavior: 'smooth' })
  panel.querySelector('input:not(:disabled), textarea, select, button')?.focus({ preventScroll: true })
}

function jumpToError() {
  const panel = errorPanel.value
  dismissModalError()
  nextTick(() => jumpTo(panel))
}
const showRankingConfig = computed(() => form.tournamentType === 1)
const knockoutStageSize = computed(() => (form.tournamentType === 1 ? Number(form.knockoutSlots) : participantCount.value))
const canEnableThirdPlace = computed(() => form.tournamentType !== 2 && knockoutStageSize.value >= 4)
// ——— 手写签表（纯淘汰赛手动排签）———
const manualDrawEnabled = ref(false)
const manualSlots = ref([])

// ——— 单组别名单稳定 key（审查 P1-2）：以名单内容为身份分配 key，名单中间增删后
// 既有签位/分组仍指向同一个人，不再按下标静默换人；被改名/删除者的 key 消失，
// 其签位由 syncManualSlots/syncManualGroups 清理为「未选择」。 ———
const singleRosterLabels = computed(() => players.filter((player) => player.name).map((player) => player.name))
const singleRosterKeys = ref([])
const singleRosterLines = ref([])
let singleRosterSeq = 0
watch(singleRosterLabels, (labels) => {
  const assigned = assignStableKeys(singleRosterLines.value, singleRosterKeys.value, labels, singleRosterSeq)
  singleRosterKeys.value = assigned.keys
  singleRosterLines.value = labels
  singleRosterSeq = assigned.nextSeq
})
const teamRosterLabels = computed(() => teams.map((team) => team.name || '未命名队伍'))
const teamRosterKeys = ref([])
const teamRosterLines = ref([])
let teamRosterSeq = 0
watch(teamRosterLabels, (labels) => {
  const assigned = assignStableKeys(teamRosterLines.value, teamRosterKeys.value, labels, teamRosterSeq)
  teamRosterKeys.value = assigned.keys
  teamRosterLines.value = labels
  teamRosterSeq = assigned.nextSeq
})

/** 名单项：个人赛=已填姓名的选手，团体赛=顶层 teams 顺序；key 为稳定身份 key（payload 提交时映射回下标） */
const manualRoster = computed(() => {
  if (isIndividual.value) {
    const keys = singleRosterKeys.value
    return players
      .filter((player) => player.name)
      .map((player, index) => ({ key: keys[index] || `i${index}`, label: player.name }))
  }
  const keys = teamRosterKeys.value
  return teams.map((team, index) => ({ key: keys[index] || `i${index}`, label: team.name || '未命名队伍' }))
})
const manualParticipantCount = computed(() => manualRoster.value.length)
const manualCapacity = computed(() => drawCapacityFor(manualParticipantCount.value))
const manualDrawUnavailableReason = computed(() => {
  if (manualCapacity.value > MAX_DRAW_SLOTS) return `手写签表最多支持 ${MAX_DRAW_SLOTS} 个签位`
  if (manualParticipantCount.value < 2) return '至少需要 2 个参赛单位才能手写签表'
  return ''
})
const canEnableManualDraw = computed(() => !manualDrawUnavailableReason.value)
const manualDrawValidation = computed(() => validateDrawSlots(manualSlots.value, manualRoster.value.map((item) => item.key)))
const manualDrawBlocked = computed(() => manualDrawEnabled.value && !manualDrawValidation.value.ok)

function toggleManualDraw() {
  if (manualDrawEnabled.value) {
    // 已有安排时先确认，防止误触清空签位
    if (manualPlacedCount.value > 0) {
      pendingDisableManualDraw.value = true
      return
    }
    manualDrawEnabled.value = false
    return
  }
  if (!canEnableManualDraw.value) {
    modalError.value = manualDrawUnavailableReason.value
    return
  }
  manualDrawEnabled.value = true
  syncManualSlots()
  scrollToManualPanel()
}

const manualDrawPanel = ref(null)
const manualPanelFlash = ref(false)
const manualDrawProblemsOpen = ref(false)
const pendingDisableManualDraw = ref(false)
const editorFlashMatch = ref(-1)
const editorFlashNonce = ref(0)

/** 已显式安排（名单项或轮空）的签位数量 */
const manualPlacedCount = computed(() => manualSlots.value.filter((slot) => slot !== null && slot !== '').length)

const manualDrawProblemLines = computed(() => {
  const result = manualDrawValidation.value
  const lines = []
  if (result.bothByeMatches.length) {
    lines.push(`第 ${result.bothByeMatches.map((index) => index + 1).join('、')} 场的两个签位都是轮空`)
  }
  if (result.unplacedKeys.length) lines.push(`还有 ${result.unplacedKeys.length} 个名单项没有安排签位`)
  if (result.hasEmpty) lines.push('还有签位停留在「未选择」')
  if (result.duplicatedKeys.length) lines.push('同一个名单项出现在多个签位上')
  return lines.length ? lines : [result.message || '签表尚未完成']
})

function confirmDisableManualDraw() {
  pendingDisableManualDraw.value = false
  manualDrawEnabled.value = false
}

/** 开启/跳转时把手写签表面板滚入视口并高亮，避免“点了开关没反应” */
async function scrollToManualPanel() {
  if (phone()) mobileStep.value = 3
  await nextTick()
  const el = manualDrawPanel.value
  if (!el) return
  el.scrollIntoView({ behavior: 'smooth', block: 'start' })
  manualPanelFlash.value = false
  requestAnimationFrame(() => {
    manualPanelFlash.value = true
    setTimeout(() => {
      manualPanelFlash.value = false
    }, 1800)
  })
}

function firstProblemMatchIndex() {
  const result = manualDrawValidation.value
  if (result.bothByeMatches.length) return result.bothByeMatches[0]
  const slots = manualSlots.value
  for (let index = 0; index < slots.length; index += 2) {
    if (slots[index] === '' || slots[index + 1] === '') return index / 2
  }
  return -1
}

/** 收集某个组别的手写签表/手写分组问题（无问题返回空数组），口径与 validate 的组别手写校验一致 */
function divisionManualProblemList(d, dIndex) {
  const lines = []
  const label = `「${d.name.trim() || `组别 ${dIndex + 1}`}」`
  if (d.tournamentType === 0 && d.manualDrawEnabled) {
    const unavailable = divisionDrawUnavailableReason(d, parseDivisionPlayers(d.playersText).length)
    if (unavailable) {
      lines.push(`${label}：${unavailable}`)
    } else {
      const capacity = divisionDrawCapacity(d)
      if ((d.manualSlots || []).length !== capacity) {
        lines.push(`${label}：签位数量与赛制不匹配，请关闭手写签表后重新开启`)
      } else {
        const result = validateDrawSlots(d.manualSlots, divisionRosterKeys(d))
        if (!result.ok) lines.push(`${label}：${result.message}`)
      }
    }
  }
  if (d.tournamentType === 1 && d.manualGroupsEnabled) {
    const rosterKeys = divisionRosterKeys(d)
    const unavailable = divisionGroupsUnavailableReason(d, rosterKeys.length)
    if (unavailable) {
      lines.push(`${label}：${unavailable}`)
    } else {
      const result = validateDivisionGroups(d.manualGroups, rosterKeys, divisionGroupCount(d), divisionMinPerGroup(d))
      if (!result.ok) lines.push(`${label}：${result.message}`)
    }
  }
  return lines
}

/** 提交被手写签表校验拦下时，弹出问题清单并可一键跳到问题场次 */
function onSubmitClick() {
  if (divisionMode.value) {
    const blocked = divisionDrafts
      .map((d, dIndex) => ({ localId: d.localId, problems: divisionManualProblemList(d, dIndex) }))
      .filter((item) => item.problems.length)
    if (blocked.length) {
      divisionProblemIds.value = new Set(blocked.map((item) => item.localId))
      divisionManualProblemLines.value = blocked.flatMap((item) => item.problems)
      firstProblemDivisionLocalId.value = blocked[0].localId
      divisionManualProblemsOpen.value = true
      return
    }
    submit()
    return
  }
  if (manualDrawBlocked.value) {
    manualDrawProblemsOpen.value = true
    return
  }
  if (manualGroupsBlocked.value) {
    manualGroupsProblemsOpen.value = true
    return
  }
  submit()
}

/** 多组别手写拦截弹窗：切到第一个问题组别并滚动定位 */
function jumpToDivisionManualProblem() {
  if (phone()) mobileStep.value = 3
  divisionManualProblemsOpen.value = false
  if (firstProblemDivisionLocalId.value == null) return
  activeDivisionLocalId.value = firstProblemDivisionLocalId.value
  nextTick(() => {
    divisionPanelRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  })
}

function dismissModalError() {
  modalError.value = ''
  errorPanel.value = null
  modalErrorDivisionId.value = null
}

/** 校验弹窗归属于某个组别时，切到该组别标签并滚动定位 */
function jumpToModalErrorDivision() {
  const localId = modalErrorDivisionId.value
  dismissModalError()
  if (localId == null) return
  activeDivisionLocalId.value = localId
  nextTick(() => {
    divisionPanelRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  })
}

function jumpToDrawProblem() {
  manualDrawProblemsOpen.value = false
  editorFlashMatch.value = firstProblemMatchIndex()
  editorFlashNonce.value += 1
  scrollToManualPanel()
}

/** 名单增删时把签位数组对齐到框架容量，并丢弃已不存在的名单项 */
function syncManualSlots() {
  const keys = new Set(manualRoster.value.map((item) => item.key))
  const previous = manualSlots.value
  manualSlots.value = Array.from({ length: manualCapacity.value }, (_, index) => {
    const current = previous[index]
    if (current === null) return null
    return keys.has(current) ? current : DRAW_SLOT_EMPTY
  })
}

// ——— 手写分组（小组+淘汰赛手动分组）———
const manualGroupsEnabled = ref(false)
/** 二维数组：元素 = 该组名单项 key（= 创建页名单提交顺序的 0-based 下标字符串），组内顺序即组内座次 */
const manualGroups = ref([])
const manualGroupsPanel = ref(null)
const manualGroupsPanelFlash = ref(false)
const manualGroupsProblemsOpen = ref(false)
const pendingDisableManualGroups = ref(false)

/** 契约：组数 = 淘汰名额 ÷ 每组出线（必须整除，且至少 2 个淘汰名额） */
const manualGroupCount = computed(() => {
  const slots = Number(form.knockoutSlots)
  const perGroup = Number(form.qualifiersPerGroup)
  if (!Number.isInteger(slots) || !Number.isInteger(perGroup) || perGroup < 1 || slots < 2) return 0
  if (slots % perGroup !== 0) return 0
  return slots / perGroup
})
const groupCountValid = computed(() => manualGroupCount.value >= 1)
/** 契约：每组人数下限 = max(2, 每组出线) */
const manualMinPerGroup = computed(() => Math.max(2, Number(form.qualifiersPerGroup) || 0))
const manualGroupsUnavailableReason = computed(() => {
  if (!groupCountValid.value) return '淘汰名额需能被每组出线整除才能手写分组'
  const required = manualGroupCount.value * manualMinPerGroup.value
  if (manualParticipantCount.value < required) {
    return `手写分组至少需要 ${required} 个参赛单位（${manualGroupCount.value} 组 × 每组 ${manualMinPerGroup.value} 人）`
  }
  return ''
})
const canEnableManualGroups = computed(() => !manualGroupsUnavailableReason.value)
/** 已分组人数 */
const manualGroupsPlacedCount = computed(() => manualGroups.value
  .reduce((total, group) => total + (Array.isArray(group) ? group.length : 0), 0))

/** 客户端校验：组数、每组下限、每人恰属一组（全覆盖、无重复、无越界下标） */
const manualGroupsValidation = computed(() => {
  const problems = []
  if (!groupCountValid.value) {
    problems.push('淘汰名额需能被每组出线整除（至少 2 个淘汰名额）')
    return { ok: false, message: problems.join('；'), problems }
  }
  const list = manualGroups.value.map((group) => (Array.isArray(group) ? group.map((key) => String(key)) : []))
  const rosterKeys = manualRoster.value.map((item) => String(item.key))
  const known = new Set(rosterKeys)
  const seen = new Set()
  const duplicated = new Set()
  for (const group of list) {
    for (const key of group) {
      if (seen.has(key)) duplicated.add(key)
      seen.add(key)
    }
  }
  const unknownCount = [...seen].filter((key) => !known.has(key)).length
  const unplacedCount = rosterKeys.filter((key) => !seen.has(key)).length
  const shortGroups = list
    .map((group, index) => ({ index, size: group.length }))
    .filter((item) => item.size < manualMinPerGroup.value)
  if (list.length !== manualGroupCount.value) problems.push(`小组数量应为 ${manualGroupCount.value} 个`)
  if (unknownCount) problems.push(`有 ${unknownCount} 个名单项已不在名单中，请先移出`)
  if (duplicated.size) problems.push(`有 ${duplicated.size} 个名单项出现在多个小组`)
  if (unplacedCount) problems.push(`还有 ${unplacedCount} 个名单项没有分组`)
  for (const item of shortGroups) problems.push(`第 ${item.index + 1} 组不足 ${manualMinPerGroup.value} 人`)
  return { ok: !problems.length, message: problems.join('；'), problems }
})
const manualGroupsBlocked = computed(() => manualGroupsEnabled.value && !manualGroupsValidation.value.ok)
const manualGroupProblemLines = computed(() => {
  const result = manualGroupsValidation.value
  return result.problems.length ? result.problems : [result.message || '分组尚未完成']
})

function toggleManualGroups() {
  if (manualGroupsEnabled.value) {
    // 已有安排时先确认，防止误触清空分组
    if (manualGroupsPlacedCount.value > 0) {
      pendingDisableManualGroups.value = true
      return
    }
    manualGroupsEnabled.value = false
    return
  }
  if (!canEnableManualGroups.value) {
    modalError.value = manualGroupsUnavailableReason.value
    return
  }
  manualGroupsEnabled.value = true
  syncManualGroups()
  scrollToManualGroupsPanel()
}

function confirmDisableManualGroups() {
  pendingDisableManualGroups.value = false
  manualGroupsEnabled.value = false
}

/** 开启/跳转时把手写分组面板滚入视口并高亮，避免“点了开关没反应” */
async function scrollToManualGroupsPanel() {
  if (phone()) mobileStep.value = 3
  await nextTick()
  const el = manualGroupsPanel.value
  if (!el) return
  el.scrollIntoView({ behavior: 'smooth', block: 'start' })
  manualGroupsPanelFlash.value = false
  requestAnimationFrame(() => {
    manualGroupsPanelFlash.value = true
    setTimeout(() => {
      manualGroupsPanelFlash.value = false
    }, 1800)
  })
}

/**
 * 名单/组数变化时对齐 groups：组数不足补空组；已不存在的名单项与重复项清理掉。
 * 组数减少时被裁掉的小组成员退回「未分组」（由用户在下方面板重新安排），避免座次被静默迁移。
 */
function syncManualGroups() {
  const count = manualGroupCount.value
  if (!count) {
    manualGroups.value = []
    return
  }
  const keys = new Set(manualRoster.value.map((item) => String(item.key)))
  const seen = new Set()
  manualGroups.value = Array.from({ length: count }, (_, index) => {
    const group = Array.isArray(manualGroups.value[index]) ? manualGroups.value[index] : []
    const cleaned = []
    for (const raw of group) {
      const key = String(raw)
      if (!keys.has(key) || seen.has(key)) continue
      seen.add(key)
      cleaned.push(key)
    }
    return cleaned
  })
}

/** 提交被分组校验拦下时，跳到分组面板处理 */
function jumpToGroupProblem() {
  manualGroupsProblemsOpen.value = false
  scrollToManualGroupsPanel()
}
const roundRuleScopes = computed(() => (supportsRoundRules.value
  ? buildRoundRuleScopes(form.tournamentType, knockoutCapacity())
  : []))
const activeRoundRuleSegments = computed(() => form.roundRuleSegments.filter((segment) => segment.scopeKeys.length))
const roundRuleDrawerHint = computed(() => {
  if (form.tournamentType === 1) return `小组赛 + ${Math.log2(form.knockoutSlots)} 轮淘汰赛`
  return `${form.knockoutRounds} 轮淘汰赛`
})
const rankingTemplateOptions = computed(() => {
  if (isRelay.value) {
    return [
      { value: 'BADMINTON_RELAY_COMMON_1', name: '接力追分常用', desc: '胜场数 → 两队直胜 → 小分得失比' },
    ]
  }
  if (isBadmintonTeam.value) {
    return [
      { value: 'BADMINTON_TEAM_COMMON_1', name: '羽毛球团体常用', desc: '胜场数 → 胜负关系 → 场内大分 → 场内局 → 场内小分' },
    ]
  }
  if (isVolleyball.value) {
    return [
      { value: 'FIVB_VOLLEYBALL', name: 'FIVB 标准规则', desc: '胜场数 → 积分 → 胜负局比 → 得失分比 → 胜负关系' },
      { value: 'CAMPUS_VOLLEYBALL', name: '校园排球常用', desc: '胜场数 → 净胜局 → 净胜分 → 胜负关系' },
      { value: 'VOLLEYBALL_COMMON_1', name: '排球常用规则', desc: '胜场数 → 胜局 → 得失分比' },
    ]
  }
  return [
    { value: 'BWF_BADMINTON', name: 'BWF 标准规则', desc: '胜场数 → 净胜局 → 净胜分 → 胜负关系' },
    { value: 'BADMINTON_COMMON_1', name: '羽毛球常用规则', desc: '胜场数 → 净胜局 → 得失分比' },
  ]
})
const selectedRankingTemplateDesc = computed(() => (
  rankingTemplateOptions.value.find((option) => option.value === form.rankingTemplate)?.desc || ''
))

function createRule(source = form.rule) {
  return {
    bestOf: source.bestOf,
    gamesToWin: source.gamesToWin,
    pointsToWin: source.pointsToWin,
    decidingPointsToWin: isVolleyball.value ? (source.decidingPointsToWin || 15) : null,
    enableDeuce: source.enableDeuce,
    capPoint: source.capPoint,
  }
}

function createDefaultRuleForCurrentSport() {
  if (isVolleyball.value) {
    return {
      bestOf: 3,
      gamesToWin: 2,
      pointsToWin: 25,
      decidingPointsToWin: 15,
      enableDeuce: true,
      capPoint: 99,
      forceFullGames: false,
    }
  }
  return {
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    decidingPointsToWin: null,
    enableDeuce: true,
    capPoint: 30,
    forceFullGames: false,
  }
}

function knockoutCapacity() {
  if (form.tournamentType === 1) return form.knockoutSlots
  const rounds = Number(form.knockoutRounds)
  if (!Number.isInteger(rounds) || rounds < 1 || rounds > 10) return 0
  return 2 ** rounds
}

function adjustKnockoutRounds(delta) {
  const current = Number(form.knockoutRounds) || 1
  form.knockoutRounds = Math.min(10, Math.max(1, current + delta))
}

const knockoutParticipantRangeText = computed(() => {
  const rounds = Number(form.knockoutRounds)
  if (!Number.isInteger(rounds) || rounds < 1 || rounds > 10) return ''
  const minCount = rounds === 1 ? 2 : 2 ** (rounds - 1) + 1
  const maxCount = 2 ** rounds
  return `(共${minCount}-${maxCount}${isIndividual.value ? '人' : '队'})`
})

function validateKnockoutRounds(count) {
  if (form.tournamentType !== 0) return ''
  const rounds = Number(form.knockoutRounds)
  if (!Number.isInteger(rounds) || rounds < 1 || rounds > 10) return '淘汰轮数必须是1到10之间的整数'
  const minExclusive = rounds === 1 ? 1 : 2 ** (rounds - 1)
  const maxInclusive = 2 ** rounds
  if (count <= minExclusive || count > maxInclusive) {
    return `当前淘汰轮数需要${minExclusive + 1}到${maxInclusive}名参赛方`
  }
  return ''
}

function syncRoundRules(options = {}) {
  if (!supportsRoundRules.value) {
    form.roundRuleEnabled = false
    form.roundRules = []
    form.roundRuleSegments = []
    return
  }
  if (!form.roundRuleEnabled) {
    form.roundRules = []
    form.roundRuleSegments = []
    return
  }
  normalizeRoundRuleSegments(options)
  updateFlattenedRoundRules()
}

function normalizeRoundRuleSegments(options = {}) {
  const scopes = roundRuleScopes.value
  const scopeOrder = new Map(scopes.map((scope, index) => [scope.key, index]))
  const scopeKeys = new Set(scopes.map((scope) => scope.key))
  const previousRules = new Map(form.roundRules.map((item) => [roundRuleScopeKey(item.stageType, item.roundNum), item.rule]))

  if (!form.roundRuleSegments.length && !previousRules.size && scopes.length) {
    form.roundRuleSegments = [{
      id: nextRoundRuleSegmentId(),
      name: '赛段1',
      scopeKeys: [scopes[0].key],
      rule: createRule(),
    }]
    return
  }

  const segments = form.roundRuleSegments
    .map((segment) => ({
      ...segment,
      scopeKeys: segment.scopeKeys.filter((key) => scopeKeys.has(key)),
      rule: options.resetRules ? createRule() : segment.rule,
    }))

  if (!segments.length && scopes.length) {
    segments.push({
      id: nextRoundRuleSegmentId(),
      name: '赛段1',
      scopeKeys: [scopes[0].key],
      rule: options.resetRules ? createRule() : (previousRules.get(scopes[0].key) || createRule()),
    })
  }

  for (const segment of segments) {
    segment.scopeKeys.sort((left, right) => scopeOrder.get(left) - scopeOrder.get(right))
  }
  form.roundRuleSegments = segments
}

function updateFlattenedRoundRules() {
  form.roundRules = flattenSegments(form.roundRuleSegments, roundRuleScopes.value)
}

function openRoundRuleDrawer() {
  syncRoundRules()
  roundRuleDrawerOpen.value = true
}

function closeRoundRuleDrawer() {
  roundRuleDrawerOpen.value = false
}


function confirmRoundRuleSegments() {
  // 覆盖校验在 RoundRuleDrawer 组件内完成，确认即展开为 roundRules 并关闭
  updateFlattenedRoundRules()
  roundRuleDrawerOpen.value = false
}

function serializeRule(rule) {
  return {
    bestOf: rule.bestOf,
    gamesToWin: rule.gamesToWin,
    pointsToWin: rule.pointsToWin,
    decidingPointsToWin: isVolleyball.value ? rule.decidingPointsToWin : undefined,
    enableDeuce: rule.enableDeuce,
    capPoint: rule.capPoint,
    // V32：仅排球携带打满三局开关；分段赛段规则无该开关，缺省归 false（后端强校验仅放行 bestOf=3）
    forceFullGames: isVolleyball.value ? rule.forceFullGames === true : undefined,
  }
}

function ruleForThirdPlace() {
  if (!form.roundRuleEnabled || !supportsRoundRules.value) return form.rule
  const finalRound = Math.log2(knockoutCapacity())
  const finalRule = form.roundRules.find((item) => item.stageType === 1 && item.roundNum === finalRound)?.rule
  return finalRule || form.rule
}

function defaultRankingTemplateForCurrentMode() {
  return rankingTemplateOptions.value[0]?.value || 'BWF_BADMINTON'
}

function syncRankingTemplate() {
  if (!rankingTemplateOptions.value.some((option) => option.value === form.rankingTemplate)) {
    form.rankingTemplate = defaultRankingTemplateForCurrentMode()
    form.rankingPriorities = []
  }
}

function syncThirdPlaceAvailability() {
  if (!canEnableThirdPlace.value) {
    form.thirdPlaceEnabled = false
  }
}

function setBestOf(rule, bestOf) {
  rule.bestOf = Number(bestOf)
  rule.gamesToWin = Math.floor(rule.bestOf / 2) + 1
  // V32：打满三局仅支持三局两胜，切到其他局数时重置开关，避免提交被后端强校验拒绝
  if (Number(bestOf) !== 3) rule.forceFullGames = false
}

function syncSportDefaults() {
  // 非羽毛球个人赛一律退出多组别模式（组别草稿保留，切回后可继续编辑）
  if (form.sportType !== 0 || form.participantType !== 0) divisionsEnabled.value = false
  if (form.sportType === 1) {
    form.participantType = 1
    form.teamMatchTemplate = 0
    Object.assign(form.rule, createDefaultRuleForCurrentSport())
    fillMissingJerseyNumbers()
  } else {
    form.participantType = 0
    form.teamMatchTemplate = 1
    Object.assign(form.rule, createDefaultRuleForCurrentSport())
  }
  syncRankingTemplate()
  syncThirdPlaceAvailability()
  syncRoundRules({ resetRules: true })
}

function syncParticipantDefaults() {
  // 同上：非羽毛球个人赛退出多组别模式
  if (!(form.sportType === 0 && form.participantType === 0)) divisionsEnabled.value = false
  if (form.participantType === 0) {
    form.teamMatchTemplate = 0
  } else {
    form.teamMatchTemplate = 1
  }
  syncTemplateDefaults()
  syncRankingTemplate()
  syncRoundRules()
}

function syncTemplateDefaults() {
  if (isRelay.value) {
    form.rule.bestOf = 1
    form.rule.gamesToWin = 1
    form.rule.pointsToWin = 10
    form.rule.enableDeuce = false
    form.rule.capPoint = 6
  } else {
    setBestOf(form.rule, 3)
    form.rule.enableDeuce = true
    form.rule.capPoint = form.sportType === 1 ? 99 : 30
  }
  syncRankingTemplate()
  syncThirdPlaceAvailability()
  syncRoundRules()
}

function applyPlayersPaste() {
  lastGeneratedPaste.value = playerPaste.value
  const parsed = playerPaste.value
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const match = line.match(/^(\d+)[.\s、-]*(.+)$/)
      return match
        ? { seed: Number(match[1]), name: match[2].trim() }
        : { seed: null, name: line }
    })
  players.splice(0, players.length, ...parsed)
  playerListVisible.value = parsed.length > 0
  syncRoundRules()
}

function createMember(name = '', jerseyNumber = '', captain = false) {
  return { name, jerseyNumber, captain }
}

function createTeam(name = '') {
  return { id: `team-${nextTeamId++}`, name, seed: null, members: [createMember('', '', true)] }
}

function quickAddTeam() {
  const members = teamPaste.value
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line, index) => parseTeamMemberLine(line, index))
  if (!quickTeamName.value || !members.length) {
    errorPanel.value = rosterPanel.value
    modalError.value = !quickTeamName.value ? '请先填写队名' : '请粘贴队员名单'
    return
  }
  const team = { id: `team-${nextTeamId++}`, name: quickTeamName.value, seed: null, members }
  teams.push(team)
  selectedTeamId.value = team.id
  quickTeamName.value = ''
  teamPaste.value = ''
  syncRoundRules()
}

function parseTeamMemberLine(line, index) {
  if (isVolleyball.value) {
    const match = line.match(/^(.+?)\s+(\d+)$/)
    return createMember(
      match ? match[1].trim() : line,
      match ? Number(match[2]) : index + 1,
      index === 0,
    )
  }
  const name = line.replace(/^\d+[.\s、]+/, '').trim()
  return createMember(name, '', index === 0)
}

function selectTeam(teamId) {
  selectedTeamId.value = teamId
  editingTeamName.value = false
  changingCaptain.value = false
  captainCandidateIndex.value = -1
}

function startTeamNameEdit() {
  teamNameDraft.value = selectedTeam.value?.name || ''
  editingTeamName.value = true
}

function confirmTeamNameEdit() {
  if (selectedTeam.value && teamNameDraft.value) {
    selectedTeam.value.name = teamNameDraft.value
  }
  editingTeamName.value = false
}

function captainIndexOf(team) {
  const savedCaptainIndex = team.members.findIndex((member) => member.name && member.captain)
  return savedCaptainIndex >= 0
    ? savedCaptainIndex
    : team.members.findIndex((member) => member.name)
}

function isCaptainMember(team, index) {
  return captainIndexOf(team) === index
}

function startCaptainChange() {
  captainCandidateIndex.value = captainIndexOf(selectedTeam.value)
  changingCaptain.value = true
}

function confirmCaptainChange() {
  if (!selectedTeam.value || captainCandidateIndex.value < 0) return
  const candidate = selectedTeam.value.members[captainCandidateIndex.value]
  if (!candidate?.name) return
  selectedTeam.value.members.forEach((member, index) => {
    member.captain = index === captainCandidateIndex.value
  })
  changingCaptain.value = false
}

function ensureTeamCaptain(team) {
  const captainIndex = captainIndexOf(team)
  team.members.forEach((member, index) => {
    member.captain = index === captainIndex
  })
}

function deleteMember(team, memberIndex) {
  team.members.splice(memberIndex, 1)
  ensureTeamCaptain(team)
  if (changingCaptain.value) {
    captainCandidateIndex.value = captainIndexOf(team)
  }
}

function nextJerseyNumber(team) {
  const jerseys = team.members
    .map((member) => Number(member.jerseyNumber))
    .filter((number) => Number.isFinite(number) && number > 0)
  return jerseys.length ? Math.max(...jerseys) + 1 : 1
}

function fillMissingJerseyNumbers() {
  teams.forEach((team) => {
    team.members.forEach((member) => {
      const jerseyNumber = Number(member.jerseyNumber)
      if (!Number.isFinite(jerseyNumber) || jerseyNumber <= 0) {
        member.jerseyNumber = nextJerseyNumber(team)
      }
    })
  })
}

function addTeamMember(team) {
  team.members.push(createMember('', isVolleyball.value ? nextJerseyNumber(team) : ''))
}

function requestDeleteTeam(teamId) {
  pendingDeleteTeamId.value = teamId
}

function confirmDeleteTeam() {
  const teamId = pendingDeleteTeamId.value
  pendingDeleteTeamId.value = ''
  deleteTeam(teamId)
}

function deleteTeam(teamId) {
  const teamIndex = teams.findIndex((team) => team.id === teamId)
  if (teamIndex < 0) return
  teams.splice(teamIndex, 1)
  if (selectedTeamId.value !== teamId) return
  selectedTeamId.value = teams[Math.min(teamIndex, teams.length - 1)]?.id || ''
  editingTeamName.value = false
  changingCaptain.value = false
  captainCandidateIndex.value = -1
  syncRoundRules()
}

function logout() {
  clearToken()
  router.replace('/login')
}

async function loadProfile() {
  try {
    profile.value = await fetchMe()
  } catch {
    profile.value = null
  }
}

function validate() {
  lastErrorDivisionLocalId.value = null
  if (profile.value && !profile.value.profileCompleted) return '请先在微信小程序「我的」页完善资料（昵称与头像），再创建赛事'
  if (!form.name) return '请填写赛事名称'
  if (form.refereePassword && !/^\d{8,12}$/.test(form.refereePassword)) return '裁判密码需为8~12位数字'
  if (form.adminRefereePassword) {
    if (!/^\d{8,12}$/.test(form.adminRefereePassword)) return '赛务编排密码需为8~12位数字'
    if (!form.refereePassword) return '设置赛务编排密码需同时设置裁判密码'
    if (form.adminRefereePassword === form.refereePassword) return '赛务编排密码不可与裁判密码相同'
  }
  if (divisionMode.value) {
    if (divisionDrafts.length < 2) return '多组别模式至少需要2个组别'
    if (divisionDrafts.length > 16) return '组别数量不能超过16个'
    const seenDivisionNames = new Set()
    // 组别级错误记录归属（供“去处理”跳到对应标签页），非组别级错误不记录
    const fail = (localId, message) => {
      lastErrorDivisionLocalId.value = localId
      return message
    }
    for (const [dIndex, d] of divisionDrafts.entries()) {
      const divisionLabel = `组别 ${dIndex + 1}`
      if (!d.name.trim()) return fail(d.localId, `${divisionLabel}：请填写组名`)
      if (seenDivisionNames.has(d.name.trim())) return fail(d.localId, `组名「${d.name.trim()}」重复，请修改后再创建`)
      seenDivisionNames.add(d.name.trim())
      const divisionPlayerCount = countDivisionPlayers(d.playersText)
      if (divisionPlayerCount < 2) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」至少需要2名选手`)
      if (d.tournamentType === 1 && Number(d.knockoutSlots) > divisionPlayerCount) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」淘汰名额不能多于选手人数`)
      // 与后端/小程序对齐：每组出线超过 2 名仅支持单组（大循环，组数 = 淘汰名额 ÷ 每组出线 = 1）
      if (d.tournamentType === 1 && Number(d.qualifiersPerGroup) > 2 && divisionGroupCount(d) !== 1) {
        return fail(d.localId, `${divisionLabel}「${d.name.trim()}」每组出线超过2名当前仅支持单组(大循环)赛制`)
      }
      if (d.thirdPlaceEnabled) {
        const thirdPlaceCount = d.tournamentType === 1 ? Number(d.knockoutSlots) : divisionPlayerCount
        if (thirdPlaceCount < 4) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」开启季军赛需要至少4个淘汰阶段参赛单位`)
      }
      if (d.tournamentType === 0) {
        const rounds = Number(d.knockoutRounds)
        if (!Number.isInteger(rounds) || rounds < 1 || rounds > 10) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」淘汰轮数必须是1到10之间的整数`)
        const minExclusive = rounds === 1 ? 1 : 2 ** (rounds - 1)
        const maxInclusive = 2 ** rounds
        if (divisionPlayerCount <= minExclusive || divisionPlayerCount > maxInclusive) {
          return fail(d.localId, `${divisionLabel}「${d.name.trim()}」当前淘汰轮数需要${minExclusive + 1}到${maxInclusive}名选手`)
        }
      }
      // 手写签表（type0）：容量=2^轮数，签位需恰好覆盖全部选手且无双轮空
      if (d.tournamentType === 0 && d.manualDrawEnabled) {
        const unavailable = divisionDrawUnavailableReason(d, divisionPlayerCount)
        if (unavailable) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」${unavailable}`)
        if ((d.manualSlots || []).length !== divisionDrawCapacity(d)) {
          return fail(d.localId, `${divisionLabel}「${d.name.trim()}」签位数量与赛制不匹配，请关闭手写签表后重新开启`)
        }
        const drawMessage = validateDrawSlots(d.manualSlots, divisionRosterKeys(d)).message
        if (drawMessage) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」${drawMessage}`)
      }
      // 手写分组（type1）：组数=淘汰名额÷每组出线，全覆盖且每组不少于下限
      if (d.tournamentType === 1 && d.manualGroupsEnabled) {
        const rosterKeys = divisionRosterKeys(d)
        const unavailable = divisionGroupsUnavailableReason(d, rosterKeys.length)
        if (unavailable) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」${unavailable}`)
        const groupsMessage = validateDivisionGroups(d.manualGroups, rosterKeys, divisionGroupCount(d), divisionMinPerGroup(d)).message
        if (groupsMessage) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」${groupsMessage}`)
      }
      // 分段规则覆盖校验：后端创建期要求完整覆盖该组别全部作用域（缺失/多出整单拒绝）
      if (d.roundRuleEnabled) {
        const coverageError = validateSegmentCoverage(d.roundRuleSegments || [], divisionRoundRuleScopes(d))
        if (coverageError) return fail(d.localId, `${divisionLabel}「${d.name.trim()}」${coverageError}`)
        for (const segment of d.roundRuleSegments) {
          const ruleError = checkDivisionRule(`${divisionLabel}「${d.name.trim()}」`, `赛段「${segment.name || '未命名赛段'}」`, segment.rule)
          if (ruleError) return fail(d.localId, ruleError)
        }
      }
      const ruleError = checkDivisionRule(`${divisionLabel}「${d.name.trim()}」`, '', d.rule)
      if (ruleError) return fail(d.localId, ruleError)
      if (d.tournamentType === 1) {
        const knockoutRuleError = checkDivisionRule(`${divisionLabel}「${d.name.trim()}」`, '淘汰赛', d.knockoutRule)
        if (knockoutRuleError) return fail(d.localId, knockoutRuleError)
      }
    }
    return ''
  }
  if (manualDrawEnabled.value) {
    if (manualSlots.value.length !== manualCapacity.value) return '签位数量与参赛单位数不匹配，请核对名单后重新填写'
    const manualDrawError = manualDrawValidation.value.message
    if (manualDrawError) return manualDrawError
  }
  if (manualGroupsEnabled.value) {
    const manualGroupsError = manualGroupsValidation.value.message
    if (manualGroupsError) return manualGroupsError
  }
  if (isIndividual.value) {
    const validPlayers = players.filter((player) => player.name)
    if (validPlayers.length < 2) return '个人赛至少需要2名选手'
    const knockoutRoundsError = validateKnockoutRounds(validPlayers.length)
    if (knockoutRoundsError) return knockoutRoundsError
    if (form.tournamentType === 1 && Number(form.knockoutSlots) > validPlayers.length) return '淘汰名额不能多于选手人数'
    // 与后端/小程序对齐：每组出线超过 2 名仅支持单组（大循环）赛制，多组时前端拦截提交
    if (form.tournamentType === 1 && Number(form.qualifiersPerGroup) > 2 && divisionGroupCount(form) !== 1) return '每组出线超过2名当前仅支持单组(大循环)赛制'
    if (form.roundRuleEnabled && !supportsRoundRules.value) return '当前赛制不支持分轮规则'
    if (form.roundRuleEnabled) {
      const roundRuleSegmentError = validateSegmentCoverage(form.roundRuleSegments, roundRuleScopes.value)
      if (roundRuleSegmentError) return roundRuleSegmentError
      for (const segment of form.roundRuleSegments) {
        const ruleError = checkDivisionRule('', `赛段「${segment.name || '未命名赛段'}」`, segment.rule)
        if (ruleError) return ruleError
      }
    }
    if (form.roundRuleEnabled && !form.roundRules.length) return '请先生成选手名单后再启用分轮规则'
    return ''
  }

  if (teams.length < 2) return '至少需要2支队伍'
  const seenSeeds = new Set()
  for (const team of teams) {
    if (team.seed === null || team.seed === undefined || team.seed === '') continue
    const seed = Number(team.seed)
    if (!Number.isInteger(seed) || seed < 1) return `${team.name || '未命名队伍'} 的种子序号必须是正整数`
    if (seenSeeds.has(seed)) return `种子序号 ${seed} 重复，请修改后再创建比赛`
    seenSeeds.add(seed)
  }
  const knockoutRoundsError = validateKnockoutRounds(teams.length)
  if (knockoutRoundsError) return knockoutRoundsError
  if (form.tournamentType === 1 && Number(form.knockoutSlots) > teams.length) return '淘汰名额不能多于队伍数'
  // 与后端/小程序对齐：每组出线超过 2 名仅支持单组（大循环）赛制，多组时前端拦截提交
  if (form.tournamentType === 1 && Number(form.qualifiersPerGroup) > 2 && divisionGroupCount(form) !== 1) return '每组出线超过2名当前仅支持单组(大循环)赛制'
  if (form.roundRuleEnabled && !supportsRoundRules.value) return '当前赛制不支持分轮规则'
  if (form.roundRuleEnabled) {
    const roundRuleSegmentError = validateSegmentCoverage(form.roundRuleSegments, roundRuleScopes.value)
    if (roundRuleSegmentError) return roundRuleSegmentError
    for (const segment of form.roundRuleSegments) {
      const ruleError = checkDivisionRule('', `赛段「${segment.name || '未命名赛段'}」`, segment.rule)
      if (ruleError) return ruleError
    }
  }
  if (form.roundRuleEnabled && !form.roundRules.length) return '请先生成参赛名单后再启用分轮规则'
  for (const team of teams) {
    if (!team.name) return '请填写所有队伍名称'
    const validMembers = team.members.filter((member) => member.name)
    if (isVolleyball.value && validMembers.length < 6) return `${team.name} 至少需要6名球员`
    if (!isVolleyball.value && validMembers.length < 2) return `${team.name} 至少需要2名成员`
    if (isVolleyball.value) {
      const jerseys = new Set()
      for (const member of validMembers) {
        if (!Number.isFinite(Number(member.jerseyNumber)) || Number(member.jerseyNumber) <= 0) return `${team.name} 存在无效号码`
        if (jerseys.has(Number(member.jerseyNumber))) return `${team.name} 号码不能重复`
        jerseys.add(Number(member.jerseyNumber))
      }
    }
    if (isRelay.value && validMembers.length < form.rule.capPoint) return `${team.name} 人数不能少于轮转人数`
  }
  return ''
}

function buildPayload() {
  if (divisionMode.value) {
    return {
      name: form.name.trim(),
      location: form.location.trim() || undefined,
      sportType: 0,
      participantType: 0,
      teamMatchTemplate: 0,
      refereePassword: form.refereePassword.trim() || undefined,
      adminRefereePassword: form.adminRefereePassword.trim() || undefined,
      divisions: divisionDrafts.map((d) => {
        const manualDraw = d.tournamentType === 0 && d.manualDrawEnabled
        const manualGroups = d.tournamentType === 1 && d.manualGroupsEnabled
        // 稳定 key → 名单下标：签位/分组按 key 存储人，payload 提交时映射回 0-based 下标（审查 P1-2）
        const rosterIndexByKey = new Map(divisionRosterItems(d).map((item, index) => [item.key, index]))
        return {
          name: d.name.trim(),
          tournamentType: d.tournamentType,
          knockoutRounds: d.tournamentType === 0 ? Number(d.knockoutRounds) : undefined,
          knockoutSlots: d.tournamentType === 1 ? Number(d.knockoutSlots) : undefined,
          qualifiersPerGroup: d.tournamentType === 1 ? Number(d.qualifiersPerGroup) : undefined,
          roundRobinRounds: d.tournamentType === 2 ? Number(d.roundRobinRounds) : undefined,
          // 排名配置随组别独立：仅“小组赛+淘汰赛”(1) / “循环赛”(2) 组别需要，纯淘汰组别不传
          rankingTemplate: d.tournamentType === 1 || d.tournamentType === 2 ? d.rankingTemplate : undefined,
          thirdPlaceEnabled: d.thirdPlaceEnabled,
          rule: divisionRulePayload(d.rule),
          // 分段规则：启用时按赛段展开（须完整覆盖该组别全部作用域，后端全有或全无）；
          // 关闭时 type1 维持"小组赛=基础规则、淘汰各轮统一=淘汰赛规则"的既有形态，type0 不发
          ...divisionRoundRuleFields(d),
          // 季军赛规则：分段启用时沿用决赛段规则，否则沿用组别基础规则（与单组别语义一致）
          thirdPlaceRule: d.tournamentType !== 2 && d.thirdPlaceEnabled
            ? divisionRulePayload(finalDivisionThirdPlaceRule(d))
            : undefined,
          // 手写签表/手写分组：仅对应赛制的组别随 payload 提交，缺省即后端 auto 行为
          drawMode: manualDraw ? 'manual' : manualGroups ? 'manual-groups' : undefined,
          knockoutSlotOrder: manualDraw
            ? d.manualSlots.map((slot) => (slot === null || slot === DRAW_SLOT_EMPTY ? null : rosterIndexByKey.get(slot)))
            : undefined,
          groups: manualGroups
            ? d.manualGroups.map((group) => group.map((key) => rosterIndexByKey.get(key)))
            : undefined,
          players: parseDivisionPlayers(d.playersText).map((p) => ({
            name: p.name,
            seed: p.seed === null ? undefined : p.seed,
          })),
        }
      }),
    }
  }
  const thirdPlaceRule = ruleForThirdPlace()
  // 稳定 key → 名单下标：签位/分组按 key 存储人，payload 提交时映射回 0-based 下标（审查 P1-2）
  const rosterIndexByKey = new Map(manualRoster.value.map((item, index) => [item.key, index]))
  const base = {
    name: form.name,
    location: form.location || undefined,
    sportType: form.sportType,
    tournamentType: form.tournamentType,
    knockoutRounds: form.tournamentType === 0 ? form.knockoutRounds : undefined,
    knockoutSlots: form.tournamentType === 1 ? form.knockoutSlots : undefined,
    qualifiersPerGroup: form.tournamentType === 1 ? form.qualifiersPerGroup : undefined,
    roundRobinRounds: form.tournamentType === 2 ? form.roundRobinRounds : undefined,
    refereePassword: form.refereePassword || undefined,
    adminRefereePassword: form.adminRefereePassword.trim() || undefined,
    // 手写签表：drawMode=manual 时提交签位顺序（元素=名单提交顺序下标，null=轮空），缺省即后端原有的 auto 行为
    drawMode: manualGroupsEnabled.value && form.tournamentType === 1 && !divisionMode.value
      ? 'manual-groups'
      : (manualDrawEnabled.value ? 'manual' : undefined),
    knockoutSlotOrder: manualDrawEnabled.value
      ? manualSlots.value.map((slot) => (slot === null || slot === DRAW_SLOT_EMPTY ? null : rosterIndexByKey.get(slot)))
      : undefined,
    // 手写分组：drawMode=manual-groups 时提交二维分组（元素=名单提交顺序下标，组内顺序即组内座次），缺省即后端自动分组
    groups: manualGroupsEnabled.value && form.tournamentType === 1 && !divisionMode.value
      ? manualGroups.value.map((group) => group.map((key) => rosterIndexByKey.get(key)))
      : undefined,
    rankingTemplate: form.tournamentType === 1 ? form.rankingTemplate : undefined,
    rankingPriorities: form.tournamentType === 1 && form.rankingTemplate === 'CUSTOM'
      ? form.rankingPriorities
      : undefined,
    thirdPlaceEnabled: form.tournamentType !== 2 && form.thirdPlaceEnabled,
    thirdPlaceRule: form.tournamentType !== 2 && form.thirdPlaceEnabled
      ? serializeRule({
        ...thirdPlaceRule,
        bestOf: isRelay.value ? 1 : thirdPlaceRule.bestOf,
        gamesToWin: isRelay.value ? 1 : thirdPlaceRule.gamesToWin,
        enableDeuce: isRelay.value ? false : thirdPlaceRule.enableDeuce,
        // 季军赛是淘汰赛，恒不打满三局（对齐小程序与后端 fromThirdPlace 语义）
        forceFullGames: false,
      })
      : undefined,
    rule: serializeRule({
      ...form.rule,
      bestOf: isRelay.value ? 1 : form.rule.bestOf,
      gamesToWin: isRelay.value ? 1 : form.rule.gamesToWin,
      enableDeuce: isRelay.value ? false : form.rule.enableDeuce,
    }),
    roundRuleEnabled: form.roundRuleEnabled && supportsRoundRules.value,
    roundRules: form.roundRuleEnabled && supportsRoundRules.value
      ? form.roundRules.map((item) => ({
        stageType: item.stageType,
        roundNum: item.roundNum,
        rule: serializeRule(item.rule),
      }))
      : undefined,
  }

  if (isIndividual.value) {
    return {
      ...base,
      participantType: 0,
      teamMatchTemplate: 0,
      players: players.filter((player) => player.name).map((player) => ({
        name: player.name,
        seed: player.seed || undefined,
      })),
    }
  }

  return {
    ...base,
    participantType: 1,
    teamMatchTemplate: isBadmintonTeam.value ? form.teamMatchTemplate : 0,
    teams: teams.map((team) => {
      const validMembers = team.members.filter((member) => member.name)
      const savedCaptainIndex = validMembers.findIndex((member) => member.captain)
      const captainIndex = savedCaptainIndex >= 0 ? savedCaptainIndex : 0
      return {
        name: team.name,
        seed: team.seed === null || team.seed === undefined || team.seed === '' ? undefined : Number(team.seed),
        members: validMembers.map((member, memberIndex) => ({
          name: member.name,
          jerseyNumber: isVolleyball.value ? Number(member.jerseyNumber) : undefined,
          captain: memberIndex === captainIndex,
        })),
      }
    }),
  }
}

async function submit() {
  dismissModalError()
  success.value = ''
  const validationError = validate()
  if (validationError) {
    modalError.value = validationError
    // 错误归属某组别时：tab 打点 + 弹窗提供“去处理”跳转
    if (lastErrorDivisionLocalId.value != null) {
      modalErrorDivisionId.value = lastErrorDivisionLocalId.value
      divisionProblemIds.value = new Set([lastErrorDivisionLocalId.value])
    } else if (!profile.value || profile.value.profileCompleted) {
      if (!form.name) errorPanel.value = basicPanel.value
      else if (validationError.includes('密码')) errorPanel.value = accessPanel.value
      else if (divisionMode.value) errorPanel.value = divisionsPanel.value
      else if (/淘汰轮数|淘汰名额|出线|赛段|分轮规则/.test(validationError)) errorPanel.value = rulesPanel.value
      else errorPanel.value = rosterPanel.value
    }
    return
  }
  divisionProblemIds.value = new Set()
  if (!divisionMode.value && form.roundRuleEnabled && supportsRoundRules.value) {
    updateFlattenedRoundRules()
  }
  syncRankingTemplate()
  syncThirdPlaceAvailability()
  submitting.value = true
  try {
    const res = await createTournament(buildPayload())
    deleteDraft()
    dirty = false
    success.value = `创建成功：${res.tournamentId}`
    setTimeout(() => router.push('/lobby'), 700)
  } catch (err) {
    modalError.value = err?.message || '创建失败'
  } finally {
    submitting.value = false
  }
}

applyPlayersPaste()
watch(
  () => [form.tournamentType, form.knockoutRounds, form.knockoutSlots, form.teamMatchTemplate, form.roundRuleEnabled, participantCount.value],
  () => {
    syncRankingTemplate()
    syncThirdPlaceAvailability()
    syncRoundRules()
  },
)
// 手写签表：名单变化时同步签位容量；单组别模式下赛制/运动/参赛形式变化后自动关闭，
// 避免残留无效签位（多组别的手写状态由 DivisionFormPanel 按组别自行清理）
watch(
  () => [manualDrawEnabled.value, manualRoster.value.map((item) => item.key).join(',')],
  () => {
    if (manualDrawEnabled.value) syncManualSlots()
  },
)
watch(
  () => [form.tournamentType, form.sportType, form.participantType],
  ([type, , participant], [prevType, , prevParticipant] = []) => {
    // 参赛形式切换后单/队伍是两个键空间，共享的手写安排不可跨形态沿用（复审 P3）
    if (participant !== prevParticipant) {
      manualDrawEnabled.value = false
      manualSlots.value = []
      return
    }
    // 单组别模式：赛制变化后关闭手写签表，避免残留无效签位
    if (type !== 0) {
      manualDrawEnabled.value = false
      manualSlots.value = []
    }
  },
)
// 名单不再满足手写签表条件（如扩到 64 签位上限外）时自动关闭开关，避免卡死在开启态（审查 P2-3）；
// 只关开关不清数据：签位保留，重新满足条件后开启即可继续（对齐多组别面板与关闭弹窗的"数据保留"承诺）
watch(manualDrawUnavailableReason, (reason) => {
  if (reason && manualDrawEnabled.value) {
    manualDrawEnabled.value = false
  }
})
// 手写分组：名单/组数变化时同步分组数组；单组别模式下赛制/运动/参赛形式变化后自动关闭，
// 避免残留无效分组（多组别的手写状态由 DivisionFormPanel 按组别自行清理）
watch(
  () => [manualGroupsEnabled.value, manualRoster.value.map((item) => item.key).join(','), manualGroupCount.value],
  () => {
    if (manualGroupsEnabled.value) syncManualGroups()
  },
)
watch(
  () => [form.tournamentType, form.sportType, form.participantType],
  ([type, , participant], [prevType, , prevParticipant] = []) => {
    // 同上：参赛形式切换后手写分组的键空间失效
    if (participant !== prevParticipant) {
      manualGroupsEnabled.value = false
      manualGroups.value = []
      return
    }
    // 单组别模式：赛制变化后关闭手写分组，避免残留无效分组
    if (type !== 1) {
      manualGroupsEnabled.value = false
      manualGroups.value = []
    }
  },
)
// 进入多组别模式时清掉单组别模式的手写状态：两套状态分属互斥的 payload 分支，防止残留
watch(divisionsEnabled, (enabled) => {
  if (!enabled) return
  manualDrawEnabled.value = false
  manualSlots.value = []
  manualGroupsEnabled.value = false
  manualGroups.value = []
  if (!divisionDrafts.some((d) => d.localId === activeDivisionLocalId.value)) {
    activeDivisionLocalId.value = divisionDrafts[0]?.localId ?? null
  }
})
const phone = () => window.matchMedia('(max-width:599px)').matches
const draftWarning = ref('')
const draftKey = computed(() => profile.value?.id ? 'eunomia.create.v1:' + profile.value.id : '')
let restoring = false
let dirty = false
let timer
const ttl = 86400000
function deleteDraft() {
  clearTimeout(timer)
  try { if (draftKey.value) localStorage.removeItem(draftKey.value) } catch { draftWarning.value = '本机存储不可用' }
  draftAvailable.value = false
}
function readDraft() {
  if (!draftKey.value) return
  try {
    const d = JSON.parse(localStorage.getItem(draftKey.value))
    if (!d) return
    if (Date.now() - d.savedAt < ttl && d.safeForm && [d.players,d.teams,d.divisions].every(Array.isArray)) return d
    deleteDraft()
  } catch { draftWarning.value = '无法读取本机草稿' }
}
function saveDraft() {
  clearTimeout(timer)
  if (!dirty || restoring || !draftKey.value || draftAvailable.value || success.value) return
  try {
    const safeForm = Object.fromEntries(Object.entries(form).filter(([k]) => !/password/i.test(k)))
    localStorage.setItem(draftKey.value, JSON.stringify({
      savedAt: Date.now(), safeForm, players, teams, divisions: divisionDrafts, multi: divisionsEnabled.value,
      paste: playerPaste.value, teamPaste: teamPaste.value, generated: lastGeneratedPaste.value,
      keys: singleRosterKeys.value, teamKeys: teamRosterKeys.value, singleRosterSeq, teamRosterSeq,
      slots: manualDrawEnabled.value ? manualSlots.value : null,
      groups: manualGroupsEnabled.value ? manualGroups.value : null,
    }))
    draftWarning.value = ''
  } catch { draftWarning.value = '草稿未保存，请检查浏览器存储空间' }
}
async function restoreDraft() {
  const d = readDraft()
  if (!d || (dirty && !window.confirm('恢复草稿会替换当前表单，继续吗？'))) return
  restoring = true
  try {
    for (const key of Object.keys(form)) {
      if (/password/i.test(key)) form[key] = ''
      else if (Object.hasOwn(d.safeForm,key)) form[key] = d.safeForm[key]
    }
    players.splice(0, players.length, ...d.players)
    teams.splice(0, teams.length, ...d.teams)
    divisionDrafts.splice(0, divisionDrafts.length, ...d.divisions)
    nextDivisionLocalId = Math.max(0, ...d.divisions.map(row => Number(row.localId))) + 1
    nextTeamId = Math.max(0, ...d.teams.map(row => Number(row.id.split('-').pop()))) + 1
    divisionsEnabled.value = d.multi
    activeDivisionLocalId.value = d.divisions[0]?.localId
    selectedTeamId.value = d.teams[0]?.id || ''
    playerPaste.value = d.paste
    lastGeneratedPaste.value = d.generated
    teamPaste.value = d.teamPaste
    playerListVisible.value = !!players.length
    await nextTick()
    singleRosterKeys.value = d.keys
    teamRosterKeys.value = d.teamKeys
    singleRosterSeq = d.singleRosterSeq
    teamRosterSeq = d.teamRosterSeq
    manualDrawEnabled.value = !!d.slots
    manualSlots.value = d.slots || []
    manualGroupsEnabled.value = !!d.groups
    manualGroups.value = d.groups || []
    mobileStep.value = 1
    draftAvailable.value = false
    dirty = true
    await nextTick()
  } catch { draftWarning.value = '恢复失败，请核对名单和赛制' }
  finally { restoring = false }
}
function goMobileStep(step) {
  if (step > mobileStep.value) {
    const problem = validate()
    if (problem && (!form.name.trim() || problem.includes('密码') || step === 4 ||
      (step === 3 && /淘汰轮数|分轮规则|赛段/.test(problem)))) {
      if (lastErrorDivisionLocalId.value != null) activeDivisionLocalId.value = lastErrorDivisionLocalId.value
      modalError.value = problem
      mobileStep.value = !form.name.trim() || problem.includes('密码') ? 1 : !divisionMode.value && /淘汰轮数|分轮规则|赛段/.test(problem) ? 2 : 3
      return
    }
  }
  mobileStep.value = step
  window.scrollTo(0,0)
}
watch([form, players, teams, divisionDrafts, divisionsEnabled, playerPaste, teamPaste, manualSlots, manualGroups, manualDrawEnabled, manualGroupsEnabled], () => {
  if (restoring || success.value) return
  dirty = true
  clearTimeout(timer)
  timer = setTimeout(saveDraft, 400)
}, { deep: true })
function beforeLeave(event) {
  saveDraft()
  if (dirty && (!draftKey.value || draftWarning.value || draftAvailable.value)) {
    event.preventDefault()
    event.returnValue = ''
  }
}
onBeforeRouteLeave(to => {
  saveDraft()
  return !dirty || to.path === '/login' || window.confirm(draftKey.value && !draftWarning.value && !draftAvailable.value
    ? '草稿已保留 24 小时，口令不会保存。确定离开？' : '当前修改未保存，确定离开？')
})
onMounted(async () => {
  window.addEventListener('pagehide', saveDraft)
  window.addEventListener('beforeunload', beforeLeave)
  await loadProfile()
  draftAvailable.value = !!readDraft()
})
onUnmounted(() => {
  clearTimeout(timer)
  window.removeEventListener('pagehide', saveDraft)
  window.removeEventListener('beforeunload', beforeLeave)
})
</script>
<style scoped>
.create-page h1 {
  margin: 0 0 20px;
}
.create-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(310px, 27vw, 380px);
  align-items: start;
  gap: 20px;
}
.create-main .panel, .access-options, .divisions-panel > div {
  scroll-margin-top: 82px;
  min-width: 0;
}
.create-page .panel { margin-bottom: 0; }
.create-main h2::before, .creation-rail h2::before {
  display: none;
}
.create-main h2, .creation-rail h2 {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 18px;
  margin: 0;
}
.section-no {
  color: var(--accent);
  font-size: 14px;
  font-weight: 750;
  font-variant-numeric: tabular-nums;
}
.tournament-basic-grid, .rule-config-panel > .field-grid, .access-options .field-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  align-items: start;
  gap: 16px;
}
.wide-field {
  grid-column: span 2;
}
.wide-field em {
  color: var(--danger);
}
.create-main label:not(.inline-toggle) {
  min-width: 0;
  gap: 7px;
}
.create-main label:not(.inline-toggle) > span {
  padding-left: 0;
  font-size: 14px;
}
.create-page .inline-toggle {
  min-height: 42px;
  font-size: 14px;
  justify-self: stretch;
}
.create-page small {
  font-size: 13px;
  line-height: 1.5;
  color: var(--muted);
}
.create-page small.error-text {
  color: var(--danger);
}
.tournament-basic-grid {
  margin-top: 18px;
}
.access-options {
  margin-top: 16px;
  border-top: 1px solid var(--line);
  padding-top: 14px;
}
.access-options summary {
  color: var(--text);
  cursor: pointer;
  font-size: 14px;
}
.access-options summary span {
  margin-left: 6px;
  color: var(--muted);
  font-size: 13px;
}
.access-options .field-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  margin-top: 14px;
}
.rule-config-panel {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 18px;
}
.rule-config-panel .base-rule-grid {
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding-top: 16px;
  border-top: 1px solid var(--line);
}
.rule-config-panel .field-grid, .rule-config-panel .round-rule-panel {
  margin-top: 0;
}
.rule-config-panel .rule-cap-field input {
  width: 100%;
}
.rule-config-panel .is-overridden label > span,
.rule-config-panel .is-overridden input, .rule-config-panel .is-overridden select {
  color: var(--muted);
}
.rule-config-panel .manual-draw-toggle-field, .rule-config-panel .manual-groups-toggle-field {
  order: 1;
}
.manual-draw-panel {
  margin-top: 18px;
}
.player-paste-actions, .team-paste-actions {
  align-items: center;
  flex-wrap: wrap;
}
.team-name-cell {
  text-align: left;
  background: transparent;
  border: 0;
  color: inherit;
  overflow-wrap: anywhere;
}
.creation-rail {
  display: flex;
  flex-direction: column;
  position: sticky;
  top: 84px;
  max-height: calc(100dvh - 100px);
  gap: 18px;
  min-width: 0;
}
.creation-rail .panel {
  padding: 18px;
}
.creation-overview {
  flex: none;
}
.creation-overview nav {
  margin: 12px 0 18px;
}
.creation-overview nav button {
  display: flex;
  align-items: center;
  width: 100%;
  gap: 8px;
  border: none;
  border-bottom: 1px solid var(--line);
  padding: 12px 0;
  text-align: left;
  background: transparent;
  color: var(--muted);
  font-size: 14px;
}
.creation-overview nav button::after {
  content: '';
  width: 6px;
  height: 6px;
  transform: rotate(45deg);
  border-top: 1px solid;
  border-right: 1px solid;
  margin-right: 3px;
}
.creation-overview nav strong {
  margin-left: auto;
  color: var(--heading);
  font-weight: 600;
}
.creation-overview nav button:hover,
.creation-overview nav button:hover strong {
  color: var(--accent);
}
.match-submit-action {
  width: 100%;
}
.roster-hint {
  font-size: 13px;
  line-height: 1.5;
  margin-bottom: 12px;
  color: var(--warn-ink);
  background: var(--warn-bg);
  border-radius: 6px;
  padding: 8px;
}
.creation-rail .player-table {
  width: 100%;
  margin-bottom: 12px;
}
.creation-rail .player-table .row {
  grid-template-columns: 60px minmax(0, 1fr);
}
.creation-rail .row.header {
  position: sticky;
  top: -18px;
  background: var(--panel-solid);
  z-index: 1;
}
.creation-rail .row input {
  min-width: 0;
}
.creation-rail .row input:focus {
  box-shadow: inset 0 0 0 2px var(--accent);
}
.creation-rail .team-title-line h2 {
  overflow-wrap: anywhere;
}
.profile-incomplete-banner {
  margin: 12px 0;
  padding: 10px 14px;
  border: 1px solid var(--warn-gold);
  background: var(--warn-bg);
  color: var(--warn-ink);
  border-radius: 8px;
  font-size: 14px;
  line-height: 1.6;
}
.division-toggle span {
  font-weight: normal;
}
.division-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 14px;
}
.division-tabs .active {
  color: var(--ink);
  border-color: var(--accent);
  background: var(--accent);
}
/* 校验失败/手写未完成的组别：标签右上角问题圆点 */
.division-tab.has-problem {
  position: relative;
  border-color: rgba(var(--danger-rgb), 0.62);
}
.division-tab.has-problem::after {
  content: '';
  position: absolute;
  top: -3px;
  right: -3px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--danger);
}
.division-tab-add {
  border-style: dashed;
}
.mobile-wizard-head, .mobile-step-nav, .mobile-actions { display: none; }
.rule-config-panel .manual-draw-toggle-field {
  flex: 1 1 100%;
}
.manual-draw-panel .panel-head {
  margin-bottom: 8px;
}
.manual-draw-panel > p.muted {
  margin-bottom: 10px;
  font-size: 13px;
  line-height: 1.5;
}
.manual-panel-flash {
  animation: manual-panel-flash 1.8s ease;
}

@keyframes manual-panel-flash {
  0%, 55% {
    box-shadow: 0 0 0 3px rgba(var(--focus-rgb), 0.45);
  }
  100% {
    box-shadow: none;
  }
}

.rule-config-panel .manual-groups-toggle-field {
  flex: 1 1 100%;
}
.manual-groups-panel .panel-head {
  margin-bottom: 8px;
}
.manual-groups-panel > p.muted {
  margin-bottom: 10px;
  font-size: 13px;
  line-height: 1.5;
}

@media (min-width: 1141px) {
  .rule-config-panel .knockout-format {
    grid-template-columns: 1fr 1.25fr .9fr 1fr;
  }
}
@media (max-width: 1140px) {
  .rule-config-panel > .field-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 920px), (max-height: 640px) {
  .create-layout { grid-template-columns: minmax(0, 1fr); }
  .creation-rail { position: static; max-height: none; }
  .creation-overview { order: 1; }
  .creation-rail .player-list-panel, .creation-rail .team-detail-panel { max-height: 440px; }
}
@media (max-width: 640px) {
  .tournament-basic-grid, .rule-config-panel > .field-grid.three,
  .rule-config-panel .ranking-template-panel, .access-options .field-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .wide-field { grid-column: auto; }
  .create-page .panel-head { flex-wrap: wrap; gap: 6px; }
  .team-list .team-list-item { grid-template-columns: 64px minmax(0, 1fr) auto; padding: 4px 6px; gap: 6px; }
}
.draft-bar { display:flex; flex-wrap:wrap; align-items:center; gap:8px; margin:12px 0; }
.mobile-summary { display:none }
@media(max-width:599px) {
 .mobile-step-nav { display:grid; grid-template-columns:repeat(4,1fr); gap:3px; }
 .mobile-step-nav button { background:var(--panel-solid); color:var(--text); border:1px solid var(--line); border-radius:8px; padding:3px; font-size:13px; min-height:44px; }
 .mobile-step-nav [aria-current] { background:var(--accent); color:var(--ink); }
 .create-page { padding-bottom:calc(96px + env(safe-area-inset-bottom)); }
 .create-layout { display:flex; flex-direction:column }
 .create-layout > * { width:100%; order:initial; }
 .create-layout:not([data-step="1"]) .form-grid > .panel:first-child,
 .create-layout:not([data-step="2"]) .rule-config-panel,
 .create-layout:not([data-step="2"]):not([data-step="3"]) .divisions-panel,
 .create-layout:not([data-step="3"]) .create-main > section:not(.form-grid,.divisions-panel),
 .create-layout:not([data-step="3"]) .creation-rail > section:not(.creation-overview),
 .create-layout:not([data-step="4"]) .creation-overview,
 .create-page .match-submit-action { display:none; }
 .create-layout .creation-rail { position:static; order:2; }
 .create-layout[data-step="2"] :deep(.division-players-label),
 .create-layout[data-step="2"] :deep(.division-manual-section),
 .create-layout[data-step="3"] :deep(.division-form-panel > :is(.division-rule-grid,.division-knockout-rule,.division-round-rule-panel)) { display:none; }
 .mobile-summary { display:block; overflow-wrap:anywhere; }
 .mobile-actions { display:flex; position:fixed; z-index:25; bottom:0; left:0; right:0; padding:10px 14px calc(10px + env(safe-area-inset-bottom)); gap:10px; background:var(--panel-solid); border-top:1px solid var(--line); }
 .mobile-actions .primary-action { flex:1 }
}
</style>
