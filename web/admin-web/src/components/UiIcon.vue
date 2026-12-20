<template>
  <svg xmlns="http://www.w3.org/2000/svg" :width="size" :height="size" viewBox="0 0 24 24" fill="none"
    stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">
    <path :d="paths[name]" />
  </svg>
</template>

<script setup>
defineProps({ name: { type: String, required: true }, size: { type: Number, default: 18 } })
const paths = {
  clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 7v5l3 2',
  user: 'M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a8 5 0 0 1 16 0v2Z',
  plus: 'M12 5v14M5 12h14',
  search: 'M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0Zm-2.2 5.3 5.4 5.4',
  refresh: 'M20 10a8.2 8.2 0 0 0-14-4L3 9m0-5v5h5M4 14a8.2 8.2 0 0 0 14 4l3-3m0 5v-5h-5',
  star: 'm12 3 2.8 5.9 6.5 1-4.7 4.6 1.1 6.4-5.7-3-5.7 3 1.1-6.4-4.7-4.6 6.5-1Z',
  archive: 'M3 4h18v5H3zM5 9v11h14V9M10 13h4',
  trophy: 'M6 3h12v5q0 8-6 8T6 8zM6 5H2q0 7 5 7M18 5h4q0 7-5 7M12 16v5M7 21h10',
  pin: 'M19 10c0 5-7 12-7 12S5 15 5 10a7 7 0 0 1 14 0ZM14.5 10a2.5 2.5 0 1 0-5 0 2.5 2.5 0 0 0 5 0Z',
  down: 'm6 9 6 6 6-6',
  right: 'm9 6 6 6-6 6',
  check: 'm5 12 4 4L19 6',
  dash: 'M5 12h14',
  arrow: 'M3 12h18m-7-7 7 7-7 7',
  alert: 'M10.4 4a1.86 1.86 0 0 1 3.2 0l8 14a1.85 1.85 0 0 1-1.6 2.75H4A1.85 1.85 0 0 1 2.4 18ZM12 9v4m0 4h.01',
  theme: 'M12 3a9 9 0 1 0 0 18c3 0 1-4 3-5s6 1 6-4a9 9 0 0 0-9-9ZM6.5 12h.5m1-4h.5M12 6.5h.5m3.5 2h.5',
  exit: 'M10 4H4v16h6M10 12h11m-4-4 4 4-4 4',
  court: 'M3 4h18v16H3zM12 4v16M7 4v16M17 4v16M3 12h4m10 0h4',
  shuttle: 'M3 12 11 4l10-2-2 10-8 8zM6 15 16 5m-7 13 9-11M4 13l-1 2a4 4 0 0 0 6 6l2-2',
  ball: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM12 12Q10 6 15 3M12 12Q17 10 21 16M12 12Q9 17 3 16M4 6q2 6 6 8M18 5q-3 3-2 7M8 21q4-1 7-8',
  eye: 'M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12Zm13 0a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z',
  hide: 'M3 3l18 18M9 5.5A10 10 0 0 1 12 5c6 0 10 7 10 7l-3 4M6 7Q3 9 2 12s4 7 10 7q2 0 4-1M10 10a3 3 0 0 0 4 4',
}
</script>
