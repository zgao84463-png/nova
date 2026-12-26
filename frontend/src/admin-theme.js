const key = 'studio.theme'

// Set the theme on the document so dialogs teleported outside .admin-shell inherit it too.
export function setStudioTheme(night) {
  if (night) document.documentElement.dataset.studioTheme = 'night'
  else delete document.documentElement.dataset.studioTheme
}

export function restoreStudioTheme() {
  let night = false
  try { night = localStorage.getItem(key) === 'night' } catch { /* Private browsing */ }
  setStudioTheme(night)
  return night
}

export function saveStudioTheme(night) {
  setStudioTheme(night)
  try { localStorage.setItem(key, night ? 'night' : 'day') } catch { /* Keep this tab usable. */ }
}
