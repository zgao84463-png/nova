import { onBeforeUnmount, shallowRef } from 'vue'

export const confirmation = shallowRef(null)
export function finishConfirmation(value = false) {
  const request = confirmation.value
  if (!request) return
  confirmation.value = null
  request.resolve(value)
}

// A pending action belongs to the component that requested it, never its successor.
export function useAdminConfirm() {
  const owner = Symbol()
  onBeforeUnmount(() => {
    if (confirmation.value?.owner === owner) finishConfirmation()
  })
  return (message, action = '确认', danger = false) => new Promise(resolve => {
    if (confirmation.value) return resolve(false)
    const target = document.activeElement?.closest('dialog[open]') || document.querySelector('dialog:modal') || document.body
    confirmation.value = { message, action, danger, resolve, owner, target, focus: document.activeElement }
  })
}
