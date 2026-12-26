<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { itemNumber } from '@/rtv/binding'
import RtvStudio from '@/rtv/RtvStudio.vue'

const route = useRoute()
const auth = useAuthStore()
const item = computed(() => itemNumber(route.query.item))
const session = computed(() => [auth.user?.id, item.value, route.query.ids, route.query.draft,
  itemNumber(route.query.recommendation)].join('-'))
</script>

<template>
  <RtvStudio :key="session" :item-id="item" />
</template>
