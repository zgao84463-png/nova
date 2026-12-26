<script setup>
import AdminTraffic from './AdminTraffic.vue'
defineProps({api:Function})
</script>
<template><AdminTraffic :api="api" operator /></template>
