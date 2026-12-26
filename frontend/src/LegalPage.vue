<script setup>
import './mobile.css'
import './public-theme.css'
import { computed, watch } from 'vue'
import { siteName } from './site-brand.js'
import { useSiteLanguage } from './site-i18n.js'
import { legalKeys, legalKeyForPath, legalHref } from './legal-routes.js'
import LegalDocument from './LegalDocument.vue'
const { locale, t } = useSiteLanguage()
const documentKey = legalKeyForPath(location.pathname)
const links = computed(() => legalKeys.map(key => ({ key, title: t(key), href: legalHref(key, locale.value) })))
watch(locale, value => {
  document.title = t(documentKey) + ' · ' + siteName
}, { immediate: true })
</script>

<template>
  <div class="legal-page app-shell">
    <header class="legal-page-header">
      <a class="brand" href="/"><span class="brand-mark"><i></i><i></i><i></i></span>{{ siteName }}<span class="brand-dot">.</span></a>
    </header>
    <main class="legal-page-layout">
      <aside class="legal-page-nav">
        <p class="section-eyebrow">{{ t('notice') }}</p>
        <nav :aria-label="t('notice')"><a v-for="link in links" :key="link.key" :href="link.href" :aria-current="documentKey === link.key ? 'page' : undefined">{{ link.title }}<span aria-hidden="true">↗</span></a></nav>
        <a class="legal-back-home" href="/">← {{ t('backHome') }}</a>
      </aside>
      <div class="legal-page-content"><LegalDocument :document-key="documentKey" standalone /></div>
    </main>
    <div class="legal-page-bottom">{{ t('copyright') }}</div>
  </div>
</template>
