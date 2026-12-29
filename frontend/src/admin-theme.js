const key = 'studio.theme'
const themes = ['day', 'dim', 'night']

// Both dark palettes also cover dialogs teleported outside the studio shell.
export function setStudioTheme(theme) {
  if (theme === 'night' || theme === 'dim') document.documentElement.dataset.studioTheme = theme
  else delete document.documentElement.dataset.studioTheme
}

export function restoreStudioTheme() {
  let stored
  try { stored = localStorage.getItem(key) } catch { /* Private browsing */ }
  const theme = themes.includes(stored) ? stored : 'dim'
  setStudioTheme(theme)
  return theme
}

export function saveStudioTheme(theme) {
  if (!themes.includes(theme)) return
  setStudioTheme(theme)
  try { localStorage.setItem(key, theme) } catch { /* Keep this tab usable. */ }
}
