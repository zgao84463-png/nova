<script setup>
import { computed } from 'vue'
import { siteName, brandText } from './site-brand.js'
import { useSiteLanguage } from './site-i18n.js'
import { legalDocuments, siteOperator, contactEmail, contactHref } from './legal-content.js'
const props = defineProps({ documentKey: { type: String, required: true }, standalone: Boolean })
const { t } = useSiteLanguage()
const document = computed(() => {
  const source = legalDocuments.en[props.documentKey]
  return source ? { ...source, title: brandText(source.title), lead: brandText(source.lead), sections: source.sections.map(section => ({ ...section, title: brandText(section.title), text: brandText(section.text) })) } : null
})
</script>

<template>
  <article v-if="document" class="legal-document">
    <p class="section-eyebrow">{{ siteName }} · {{ t('notice') }}</p>
    <component :is="standalone ? 'h1' : 'h2'" id="legal-title">{{ document.title }}</component>
    <p class="legal-lead">{{ document.lead }}</p>
    <section v-for="(section, index) in document.sections" :key="section.title" class="legal-section">
      <h3><span>{{ String(index + 1).padStart(2, '0') }}</span>{{ section.title }}</h3>
      <p class="legal-copy">{{ section.text }}</p>
    </section>
    <section class="legal-contact legal-section">
      <h3>{{ t('contact') }}</h3>
      <p>{{ t('operator') }}：{{ siteOperator || t('operatorPending') }}</p>
      <p v-if="contactHref"><a :href="contactHref">{{ contactEmail }}</a></p>
      <p v-else class="legal-pending">{{ t('contactPending') }}</p>
    </section>
    <small class="legal-updated">{{ t('legalUpdated') }}</small>
  </article>
</template>
