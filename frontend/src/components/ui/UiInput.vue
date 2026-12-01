<template>
  <input
    class="input"
    :class="{ 'input--code': code, 'input--disabled': disabled }"
    :value="modelValue"
    :type="type"
    :password="password"
    :maxlength="maxlength"
    :placeholder="placeholder"
    :disabled="disabled"
    placeholder-class="input__placeholder"
    @input="onInput"
  />
</template>

<script setup>
const props = defineProps({
  modelValue: { type: [String, Number], default: '' },
  placeholder: { type: String, default: '' },
  type: { type: String, default: 'text' },
  password: { type: Boolean, default: false },
  maxlength: { type: Number, default: 140 },
  code: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['update:modelValue'])

function onInput(event) {
  emit('update:modelValue', event?.detail?.value ?? '')
}
</script>
