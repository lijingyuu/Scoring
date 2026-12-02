<template>
  <view id="team-editor" class="team-editor">
    <view class="team-editor__head">
      <view>
        <text class="eyebrow">TEAM</text>
        <text class="team-editor__title display">{{ title }}</text>
      </view>
      <view class="icon-btn icon-btn--sm" hover-class="icon-btn--pressed" @tap="emit('cancel')">
        <UiIcon name="close" :size="15" />
      </view>
    </view>

    <UiField label="队伍名称">
      <UiInput
        :model-value="draft.name"
        placeholder="例如：计算机学院"
        :maxlength="30"
        @update:model-value="draft.name = $event"
      />
    </UiField>

    <view class="team-editor__bar">
      <text>成员 {{ visibleMembers.length }} 人</text>
      <text>至少 {{ minMembers }} 人</text>
    </view>

    <view
      v-for="item in visibleMembers"
      :key="item.index"
      class="team-member"
    >
      <text class="team-member__seed num">{{ pad2(item.order + 1) }}</text>
      <UiInput
        :model-value="item.member.name"
        class="team-member__name"
        placeholder="姓名"
        :maxlength="16"
        @update:model-value="item.member.name = $event"
      />
      <UiInput
        v-if="showJersey"
        :model-value="item.member.jerseyNumber"
        class="team-member__jersey"
        type="number"
        placeholder="号码"
        :maxlength="3"
        @update:model-value="item.member.jerseyNumber = $event"
      />
      <view
        class="team-member__captain"
        :class="{ 'is-active': draft.captainIndex === item.index }"
        hover-class="team-member__captain--pressed"
        @tap="setCaptain(item.index)"
      >
        <text>队长</text>
      </view>
      <view class="team-member__remove" hover-class="icon-btn--pressed" @tap="removeMember(item.index)">
        <UiIcon name="close" :size="14" />
      </view>
    </view>

    <view class="team-member team-member--new">
      <text class="team-member__seed num">＋</text>
      <UiInput v-model="newName" class="team-member__name" placeholder="继续添加姓名" :maxlength="16" />
      <UiInput
        v-if="showJersey"
        v-model="newJersey"
        class="team-member__jersey"
        type="number"
        placeholder="号码"
        :maxlength="3"
      />
      <view class="team-member__add" hover-class="btn--pressed" @tap="addMember">
        <text>添加</text>
      </view>
    </view>

    <text v-if="addError" class="field-error">{{ addError }}</text>

    <view class="team-editor__paste">
      <view class="text-link" @tap="pasteOpen = !pasteOpen">
        {{ pasteOpen ? '收起批量粘贴' : '批量粘贴名单' }}
      </view>
      <template v-if="pasteOpen">
        <textarea
          class="create-textarea"
          :value="draft.pasteText"
          placeholder="每行一名球员，可带号码：张伟 7"
          placeholder-class="input__placeholder"
          maxlength="1200"
          @input="draft.pasteText = $event.detail.value"
        />
        <view class="btn btn--paper btn--sm" hover-class="btn--pressed" @tap="emit('paste')">
          <text class="btn__text">解析粘贴</text>
        </view>
      </template>
    </view>

    <text v-if="error" class="create-error">{{ error }}</text>

    <view class="team-editor__actions">
      <view class="btn btn--paper" hover-class="btn--pressed" @tap="emit('cancel')">
        <text class="btn__text">取消</text>
      </view>
      <view class="btn btn--accent" hover-class="btn--pressed" @tap="emit('save')">
        <text class="btn__text">保存队伍</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import UiField from '@/components/ui/UiField.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiInput from '@/components/ui/UiInput.vue'
import { pad2 } from '@/utils/report-display'

const props = defineProps({
  draft: { type: Object, required: true },
  title: { type: String, default: '新增队伍' },
  showJersey: { type: Boolean, default: false },
  minMembers: { type: Number, default: 2 },
  error: { type: String, default: '' },
})

const emit = defineEmits(['save', 'cancel', 'paste'])

const pasteOpen = ref(false)
const addError = ref('')
const newName = ref('')
const newJersey = ref('')

const visibleMembers = computed(() => {
  let order = 0
  return (props.draft.members || [])
    .map((member, index) => ({ member, index }))
    .filter((item) => String(item.member?.name || '').trim() || String(item.member?.jerseyNumber || '').trim())
    .map((item) => ({ ...item, order: order++ }))
})

function nextJerseyNumber() {
  const numbers = (props.draft.members || [])
    .map((member) => Number(member?.jerseyNumber))
    .filter((number) => Number.isFinite(number) && number > 0)
  return numbers.length ? Math.max(...numbers) + 1 : 1
}

function addMember() {
  addError.value = ''
  const name = newName.value.trim()
  if (!name) {
    addError.value = '请先填写球员姓名'
    return
  }
  props.draft.members.push({
    name,
    jerseyNumber: props.showJersey ? String(newJersey.value || nextJerseyNumber()) : undefined,
  })
  newName.value = ''
  newJersey.value = ''
}

function setCaptain(index) {
  props.draft.captainIndex = props.draft.captainIndex === index ? -1 : index
}

function removeMember(index) {
  props.draft.members.splice(index, 1)
  if (props.draft.captainIndex === index) props.draft.captainIndex = -1
  else if (props.draft.captainIndex > index) props.draft.captainIndex -= 1
}
</script>
