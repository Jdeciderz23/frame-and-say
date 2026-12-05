<script setup lang="ts">
const paths = {
  folder: 'M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2Z',
  photo: 'M3 5h18v14H3z M7 9h.01 M3 16l5-4 3 3 4-5 6 6',
  layers: 'm12 3 9 5-9 5-9-5z M3 12l9 5 9-5 M3 16l9 5 9-5',
  plus: 'M12 5v14 M5 12h14',
  left: 'm15 6-6 6 6 6',
  right: 'm9 6 6 6-6 6',
  plusZoom: 'M21 21l-4-4 M3 10a7 7 0 1 0 14 0 7 7 0 0 0-14 0z M7 10h6 M10 7v6',
  minusZoom: 'M21 21l-4-4 M3 10a7 7 0 1 0 14 0 7 7 0 0 0-14 0z M7 10h6',
  fit: 'M9 4H4v5 M15 4h5v5 M20 15v5h-5 M9 20H4v-5',
  members: 'M2 19v-2a4 4 0 0 1 4-4h5a4 4 0 0 1 4 4v2 M5 7a3.5 3.5 0 1 0 7 0 3.5 3.5 0 0 0-7 0z M18 8v6 M15 11h6',
  check: 'm5 12 4 4L19 6',
  tune: 'M4 6h16 M4 12h16 M4 18h16 M8 4v4 M16 10v4 M10 16v4',
  signOut: 'M10 4H4v16h6 M10 12h10m-4-4 4 4-4 4',
  close: 'm6 6 12 12 M18 6 6 18',
} as const

defineProps<{ name: keyof typeof paths }>()
</script>

<template>
  <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"
    stroke-linecap="round" stroke-linejoin="round" width="20" height="20">
    <path :d="paths[name]" />
  </svg>
</template>
