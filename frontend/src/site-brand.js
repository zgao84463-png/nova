export const siteName = (import.meta.env?.VITE_SITE_NAME || 'NOVA').trim() || 'NOVA'
export const brandText = value => String(value ?? '').replace(/\bNOVA\b/g, siteName)
