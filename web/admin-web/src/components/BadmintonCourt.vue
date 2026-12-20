<template>
  <!-- 俯视场线以球网为对称轴。地面与竖起的网面分开投影，避免缩窄时丢掉半场。 -->
  <svg class="court-illustration" :viewBox="compact ? '0 0 224 234' : '0 0 320 132'" aria-hidden="true" focusable="false">
    <defs>
      <linearGradient id="overview-floor" x2=".9" y2="1">
        <stop stop-color="#87f5b1" stop-opacity=".42" />
        <stop offset="1" stop-color="#08c99c" stop-opacity=".12" />
      </linearGradient>
      <pattern id="overview-net" width="3.25" height="3" patternUnits="userSpaceOnUse">
        <path d="M0 3V0H3.25" stroke="white" stroke-width=".65" fill="none"/>
      </pattern>
    </defs>
    <g :transform="compact ? 'matrix(.375 -.55 .67 .31 52 205)' : 'matrix(.84 -.104 .42 .47 25.6 83)'">
      <rect x="6" y="-72" width="308" height="144" fill="#003f33" opacity=".47" transform="translate(-3 5)" />
      <rect x="6" y="-72" width="308" height="144" fill="url(#overview-floor)" />
      <g fill="none" stroke="#c3ffde" stroke-width="1.6" stroke-linejoin="round">
        <path d="M10 -68H310V68H10Z" stroke-width="2" />
        <path d="M10 -58H310 M10 58H310 M27 -68V68 M293 -68V68 M116 -68V68 M204 -68V68 M10 0H116 M204 0H310" />
      </g>
      <path d="M160 -68H180V68H160Z" fill="#002d25" opacity=".34"/>
      <line class="court-net" x1="160" y1="-68" x2="160" y2="68" stroke="#063c2c" stroke-width="2"/>
    </g>
    <!-- 两根网柱的底点对应地面变换后的 (160, ±68)。 -->
    <g :transform="compact ? 'translate(66.44 95.92) skewY(24.83) scale(1.59524 1)' : 'translate(131.44 34.4) skewY(48.21)'">
      <rect y="-27" width="57.12" height="15" fill="#063c32"/>
      <rect y="-27" width="57.12" height="15" fill="url(#overview-net)"/>
      <path d="M0 -12H57.12" stroke="#c6efc6" stroke-width=".9"/>
      <path d="M0 -27Q28.56 -25.7 57.12 -27" fill="none" stroke="white" stroke-width="2.4" />
    </g>
    <g v-for="point in posts" :key="point" :transform="'translate(' + point + ')'">
      <path d="M0 0V-28.4" stroke="#eaffaf" stroke-width="2.35" stroke-linecap="round"/>
      <path d="M-2.5 0H2.5" stroke="#deff7d" stroke-width="2.2" stroke-linecap="round"/>
    </g>
  </svg>
</template>

<script setup>
import { computed, onUnmounted, ref } from 'vue'

const phone = window.matchMedia('(max-width: 599px)')
const compact = ref(phone.matches)
const posts = computed(() => compact.value ? ['66.44 95.92', '157.56 138.08'] : ['131.44 34.4', '188.56 98.32'])
const orient = () => { compact.value = phone.matches }
phone.addEventListener('change', orient)
onUnmounted(() => phone.removeEventListener('change', orient))
</script>
