// A rendition exists only under these two specific first-episode CDN versions.
// Never derive a URL from a signed, proxied or subsequently replaced stream.
export function androidRendition(site, agent, id, number, url) {
  if (site !== 'NOVA' || !/Android/i.test(agent) || number !== 1) return ''
  const version = id === 1032 ? 'f5b2cf6ffa' : id === 1054 ? '1a76162059' : ''
  if (!version || !/^https:\/\/cdn\.novadramasshort\.com\/nova\/imports\/[\w-]+\/\d+\/hls\/1\/[a-f0-9]{24}\/index\.m3u8$/.test(url)
      || !url.includes('/hls/1/' + version)) return ''
  return url.slice(0, -'index.m3u8'.length) + 'android-2s-20261219/index.m3u8'
}
