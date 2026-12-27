import { inject, provide } from 'vue'

const draftKey = Symbol('traffic-draft')

// Only the mounted workspace may receive this one-time selection. Nothing persists in URLs or storage.
export function provideTrafficDraft(site, can, selectPanel, user) {
  let draft
  const allowed = () => user.value && can('traffic.view') && can('traffic.links.manage') && can('library.view')
  provide(draftKey, {
    start(dramaId, episode) {
      if (!allowed() || !episode || !dramaId) return
      draft = { site: site.value, owner: user.value, dramaId, episode }
      selectPanel('traffic')
    },
    take() {
      const next = draft
      draft = null
      if (next && allowed() && next.site === site.value && next.owner === user.value) {
        return { dramaId: next.dramaId, episode: next.episode }
      }
    }
  })
}

export const useTrafficDraft = () => inject(draftKey, null)
