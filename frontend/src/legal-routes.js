export const legalPaths = {
  about: '/about', terms: '/terms', privacy: '/privacy', cookies: '/cookies',
  copyrightNotice: '/copyright', minors: '/youth-protection'
}
export const legalKeys = Object.keys(legalPaths)
export const legalHref = key => legalPaths[key]
export const legalKeyForPath = path => legalKeys.find(key => legalPaths[key] === path.replace(/\/$/, ''))
