<script setup lang="ts">
defineProps<{ id?: string }>()
</script>

<template>
  <svg viewBox="0 0 120 144" fill="none" stroke="currentColor" stroke-width="1.8"
    stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
    <g v-if="id === 'han'">
      <path fill="currentColor" fill-opacity=".075" d="M49 13 27 23 5 34l6 51 18-4 5-25 6 7L21 132q39 9 78 0L80 63l6-7 5 25 18 4 6-51-22-11-22-10Z" />
      <path d="m48 14 32 44M72 14 41 58M42 17l29 41M78 17 65 35M40 58h40v7H40zM33 32l1 24m53-24-1 24M11 32l6 51m92-51-6 50M48 67l-9 65m33-65 11 66M59 68v58" />
      <path d="M77 62c-8-11-15-3 0 0 15-10 18 3 1 0l-8 17m8-16 5 19M24 124q36 8 72 0"/>
    </g>
    <g v-else-if="id === 'coat'">
      <path fill="currentColor" fill-opacity=".075" d="M49 12h22l5 6 18 8q5 2 7 13l12 56-14 4-13-46 5 78q-31 5-62 0l5-78-13 46L7 95l12-56q2-11 7-13l18-8Z"/>
      <path d="m49 12 11 41 11-41m-27 6-7 14 10 2-6 5 19 18 19-18-6-5 10-2-7-14M60 53v80M27 27q8 9 7 26m59-26q-8 9-7 26M37 93l11-13m35 13L72 80M8 89l14 4m90-4-14 4"/>
      <circle v-for="y in [65, 78, 91, 104]" :key="y" cx="55" :cy="y" r="1.35"/>
    </g>
    <g v-else>
      <path fill="currentColor" fill-opacity=".075" d="M45 27q15 8 30 0l20 8 20 30-16 11-13-15 2 56q-28 6-56 0l2-56-13 15L5 65l20-30Z"/>
      <path d="M45 27c2 17 28 17 30 0m-35 2c4 22 36 22 40 0M25 35q9 11 9 26m61-26q-9 11-9 26M32 111q28 6 56 0M9 60l16 11m86-11L95 71" />
    </g>
  </svg>
</template>
