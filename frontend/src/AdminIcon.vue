<script setup>
defineProps({ name: { type: String, default: 'film' }, size: { type: [Number, String], default: 20 } })
const paths = {
  comments: ['M21 11a9 9 0 0 1-9 9H4l-2 2V11a9 9 0 1 1 19 0Z', 'M7 10h10M7 14h6'],
  target: ['M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20','M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10','M12 12h.01'],
  close: ['m6 6 12 12M18 6 6 18'],
  image: ['M3 3h18v18H3z', 'm3 17 6-6 4 4 3-3 5 5', 'M8 7h.01'],
  film: ['M4 3h16v18H4z', 'M4 7h4M4 12h4M4 17h4M16 7h4M16 12h4M16 17h4M8 3v18M16 3v18'],
  tag: ['M3 3h8l10 10-8 8L3 11z', 'M7 7h.01'],
  upload: ['M12 16V3m-5 5 5-5 5 5', 'M4 16v4a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-4'],
  users: ['M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2', 'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8', 'M20 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75'],
  arrow: ['M7 17 17 7M7 7h10v10'],
  chevron: ['m9 5 7 7-7 7'],
  logout: ['M9 21H4V3h5', 'M9 12h12m-4-4 4 4-4 4'],
  search: ['M10.5 18a7.5 7.5 0 1 0 0-15 7.5 7.5 0 0 0 0 15', 'm16 16 5 5'],
  plus: ['M12 5v14M5 12h14'],
  play: ['m9 5 11 7-11 7z'],
  shield: ['m12 3 8 3v6c0 5-8 9-8 9s-8-4-8-9V6z', 'm8 12 3 3 5-6'],
  check: ['m5 12 4 4L19 6'],
  clock: ['M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20', 'M12 6v6l4 2'],
  receipt: ['M5 3h14v18l-3-2-4 2-4-2-3 2z', 'M8 7h8M8 11h8M8 15h5'],
  save: ['M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h12l4 4v12a2 2 0 0 1-2 2', 'M7 3v6h10V3M7 21v-8h10v8'],
  edit: ['m16 3 5 5-12 12-6 1 1-6z', 'm14 5 5 5'],
  trash: ['M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7M14 10v7'],
  folder: ['M3 7V4h6l2 3h10v13H3z'],
  alert: ['m12 3 10 18H2z', 'M12 9v4M12 17h.01'],
}
</script>

<template>
  <svg :width="size" :height="size" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path v-for="(d,index) in paths[name] || paths.film" :key="index" :d="d" /></svg>
</template>
