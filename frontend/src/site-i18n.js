import { ref, readonly } from 'vue'
import { brandText } from './site-brand.js'

export const languageOptions = [
  { value: 'zh-CN', label: '简体中文' }, { value: 'en', label: 'English' },
  { value: 'ja', label: '日本語' }, { value: 'ko', label: '한국어' }
]
const locales = languageOptions.map(option => option.value)
const locale = readonly(ref('en'))
try { localStorage.setItem('nova-locale', 'en') } catch { /* Storage may be disabled. */ }
if (typeof document !== 'undefined') document.documentElement.lang = typeof location !== 'undefined' && location.pathname.startsWith('/admin') ? 'zh-CN' : 'en'
if (typeof location !== 'undefined' && typeof history !== 'undefined' && !location.pathname.startsWith('/admin')) {
  const url = new URL(location.href)
  if (url.searchParams.has('lang')) { url.searchParams.delete('lang'); history.replaceState({}, '', url) }
}

export const messages = {
  "zh-CN": {
    "language": "语言",
    "home": "首页",
    "library": "短剧库",
    "ranking": "排行榜",
    "favorites": "我的收藏",
    "search": "搜索短剧或关键词",
    "login": "登录",
    "logout": "退出登录",
    "selected": "NOVA 精选 · 都市心动故事",
    "season": "NOVA ORIGINALS ／ 第 01 季",
    "heroSubtitle": "月光下的重逢，是救赎还是另一场失控？",
    "heroDescription": "一场关于记忆、爱与选择的浪漫悬疑。在故事的转折处，与下一次心动相遇。",
    "playNow": "立即播放",
    "save": "收藏",
    "saved": "已收藏",
    "discover": "找到你的下一部心动",
    "favoritesTitle": "你的私人片单",
    "rankingTitle": "人气好剧排行榜",
    "explore": "探索下一部心动故事",
    "viewAll": "查看全部",
    "loading": "正在加载 NOVA 片库…",
    "offline": "片库暂时无法连接",
    "retry": "重新加载",
    "noResult": "还没有找到这部剧",
    "emptyFavorites": "你的片单还是空的",
    "loginToFavorites": "登录后查看收藏",
    "editorTitle": "今晚，给自己\n一段逃离现实的时间。",
    "editorText": "从第一帧到最后一集，我们只保留让你舍不得划走的故事。",
    "editorButton": "看看本周精选",
    "quote": "“有些心动\n不需要解释。”",
    "footerTagline": "让每一分钟，都值得。",
    "copyright": "© 2026 NOVA · 开发预览",
    "welcome": "登录，继续你的\n心动旅程。",
    "loginIntro": "同步收藏与播放记录，接着上次的故事。",
    "googleLogin": "使用 Google 账户继续",
    "authNote": "账户认证由 Google 提供，NOVA 不会获取你的密码。",
    "about": "关于 NOVA",
    "terms": "用户协议",
    "privacy": "隐私政策",
    "cookies": "Cookie 政策",
    "copyrightNotice": "内容版权与免责声明",
    "minors": "未成年人保护",
    "close": "关闭",
    "legalUpdated": "最后更新：2026 年 10 月 10 日",
    "notice": "网站声明"
  },
  "en": {
    "language": "Language",
    "home": "Home",
    "library": "Library",
    "ranking": "Rankings",
    "favorites": "My list",
    "search": "Search dramas or keywords",
    "login": "Log in",
    "logout": "Log out",
    "selected": "NOVA SELECTED · CITY ROMANCE",
    "season": "NOVA ORIGINALS ／ SEASON 01",
    "heroSubtitle": "A reunion under the moonlight: redemption or another loss of control?",
    "heroDescription": "A romantic mystery about memory, love and choice. Meet your next spark at every turn.",
    "playNow": "Play now",
    "save": "Save",
    "saved": "Saved",
    "discover": "Find your next obsession",
    "favoritesTitle": "Your private list",
    "rankingTitle": "Popular drama rankings",
    "explore": "EXPLORE YOUR NEXT OBSESSION",
    "viewAll": "View all",
    "loading": "Loading the NOVA library…",
    "offline": "Library unavailable",
    "retry": "Try again",
    "noResult": "No dramas found",
    "emptyFavorites": "Your list is empty",
    "loginToFavorites": "Log in to view your list",
    "editorTitle": "Tonight, give yourself\na little escape.",
    "editorText": "From the first frame to the finale, we keep only stories you cannot swipe away from.",
    "editorButton": "See this week's pick",
    "quote": "“Some sparks\nneed no explanation.”",
    "footerTagline": "Make every minute count.",
    "copyright": "© 2026 NOVA · Development preview",
    "welcome": "Log in and continue\nyour story.",
    "loginIntro": "Sync your list and watch history.",
    "googleLogin": "Continue with Google",
    "authNote": "Authentication is provided by Google. NOVA never receives your password.",
    "about": "About NOVA",
    "terms": "Terms of use",
    "privacy": "Privacy policy",
    "cookies": "Cookie policy",
    "copyrightNotice": "Copyright & disclaimer",
    "minors": "Youth protection",
    "close": "Close",
    "legalUpdated": "Last updated: October 11, 2026",
    "notice": "Site notices"
  },
  "ja": {
    "language": "言語",
    "home": "ホーム",
    "library": "短編ドラマ",
    "ranking": "ランキング",
    "favorites": "マイリスト",
    "search": "ドラマやキーワードを検索",
    "login": "ログイン",
    "logout": "ログアウト",
    "selected": "NOVA セレクト · 都市ロマンス",
    "season": "NOVA ORIGINALS ／ シーズン 01",
    "heroSubtitle": "月明かりの再会は、救いか、また別の暴走か。",
    "heroDescription": "記憶と愛、選択をめぐるロマンチックミステリー。次のときめきに出会おう。",
    "playNow": "今すぐ再生",
    "save": "保存",
    "saved": "保存済み",
    "discover": "次のときめきを見つける",
    "favoritesTitle": "あなたのマイリスト",
    "rankingTitle": "人気ランキング",
    "explore": "次の物語を探す",
    "viewAll": "すべて見る",
    "loading": "NOVA ライブラリを読み込み中…",
    "offline": "ライブラリに接続できません",
    "retry": "再読み込み",
    "noResult": "作品が見つかりません",
    "emptyFavorites": "マイリストは空です",
    "loginToFavorites": "ログインしてマイリストを見る",
    "editorTitle": "今夜、少しだけ\n現実から逃げよう。",
    "editorText": "最初の一秒から最終話まで、スクロールしたくない物語だけを。",
    "editorButton": "今週のおすすめ",
    "quote": "「ときめきに\n説明はいらない。」",
    "footerTagline": "すべての時間を、特別に。",
    "copyright": "© 2026 NOVA · 開発プレビュー",
    "welcome": "ログインして、\n物語を続ける。",
    "loginIntro": "マイリストと視聴履歴を同期します。",
    "googleLogin": "Google で続ける",
    "authNote": "認証は Google が提供します。NOVA がパスワードを取得することはありません。",
    "about": "NOVA について",
    "terms": "利用規約",
    "privacy": "プライバシー",
    "cookies": "Cookie ポリシー",
    "copyrightNotice": "著作権と免責事項",
    "minors": "未成年者保護",
    "close": "閉じる",
    "legalUpdated": "最終更新：2026年10月10日",
    "notice": "サイトのお知らせ"
  },
  "ko": {
    "language": "언어",
    "home": "홈",
    "library": "숏드라마",
    "ranking": "랭킹",
    "favorites": "내 목록",
    "search": "드라마 또는 키워드 검색",
    "login": "로그인",
    "logout": "로그아웃",
    "selected": "NOVA 셀렉트 · 도시 로맨스",
    "season": "NOVA ORIGINALS ／ 시즌 01",
    "heroSubtitle": "달빛 아래의 재회, 구원일까 또 다른 폭주일까?",
    "heroDescription": "기억과 사랑, 선택에 관한 로맨틱 미스터리. 다음 설렘을 만나보세요.",
    "playNow": "지금 재생",
    "save": "저장",
    "saved": "저장됨",
    "discover": "다음 설렘을 찾아보세요",
    "favoritesTitle": "나만의 목록",
    "rankingTitle": "인기 드라마 랭킹",
    "explore": "다음 이야기를 찾아보세요",
    "viewAll": "전체 보기",
    "loading": "NOVA 라이브러리 불러오는 중…",
    "offline": "라이브러리에 연결할 수 없습니다",
    "retry": "다시 시도",
    "noResult": "작품을 찾을 수 없습니다",
    "emptyFavorites": "목록이 비어 있습니다",
    "loginToFavorites": "로그인 후 목록을 확인하세요",
    "editorTitle": "오늘 밤, 잠시\n현실에서 벗어나세요.",
    "editorText": "첫 장면부터 마지막 회까지, 손을 멈추게 하는 이야기만 담았습니다.",
    "editorButton": "이번 주 추천 보기",
    "quote": "“설렘에는\n설명이 필요 없어요.”",
    "footerTagline": "매 순간을 특별하게.",
    "copyright": "© 2026 NOVA · 개발 프리뷰",
    "welcome": "로그인하고\n이야기를 이어가세요.",
    "loginIntro": "목록과 시청 기록을 동기화합니다.",
    "googleLogin": "Google로 계속하기",
    "authNote": "인증은 Google에서 제공합니다. NOVA는 비밀번호를 받지 않습니다.",
    "about": "NOVA 소개",
    "terms": "이용약관",
    "privacy": "개인정보처리방침",
    "cookies": "Cookie 정책",
    "copyrightNotice": "저작권 및 면책",
    "minors": "미성년자 보호",
    "close": "닫기",
    "legalUpdated": "최종 업데이트: 2026년 10월 10일",
    "notice": "사이트 안내"
  }
}

const extraMessages = {
  "previousEpisode": ["上一集", "Previous episode", "前のエピソード", "이전 회차"],
  "nextEpisode": ["下一集", "Next episode", "次のエピソード", "다음 회차"],
  "hideDetails": ["收起详情", "Hide details", "詳細を閉じる", "상세 정보 닫기"],
  "showDetails": ["展开详情", "Show details", "詳細を表示", "상세 정보 보기"],
  "synopsis": ["剧情简介", "Synopsis", "あらすじ", "줄거리"],
  "share": ["分享", "Share", "共有", "공유"],
  "shareLink": ["播放链接", "Playback link", "再生リンク", "재생 링크"],
  "linkCopied": ["播放链接已复制", "Playback link copied", "再生リンクをコピーしました", "재생 링크가 복사되었습니다"],
  "nowWatching": ["正在观看 · 第 {number} 集", "Now watching · Episode {number}", "視聴中 · 第 {number} 話", "시청 중 · {number}화"],
  "all": [
    "全部",
    "All",
    "すべて",
    "전체"
  ],
  "episodeCount": [
    "{count} 集",
    "{count} episodes",
    "{count} 話",
    "{count}회"
  ],
  "episodes": [
    "选集",
    "Episodes",
    "エピソード",
    "에피소드"
  ],
  "heroGenre": [
    "都市爱情",
    "City romance",
    "都市ロマンス",
    "도시 로맨스"
  ],
  "heroEpisodes": [
    "示例故事",
    "Demo story",
    "デモ作品",
    "데모 스토리"
  ],
  "choice": [
    "每一个选择",
    "Every choice",
    "すべての選択が",
    "모든 선택은"
  ],
  "ending": [
    "都会改变结局",
    "changes the ending",
    "結末を変える",
    "결말을 바꿉니다"
  ],
  "works": [
    "部",
    "titles",
    "作品",
    "작품"
  ],
  "styles": [
    "种",
    "genres",
    "ジャンル",
    "장르"
  ],
  "selectedStories": [
    "精选故事 · 演示片库",
    "Selected stories · Demo catalog",
    "厳選ストーリー · デモ作品集",
    "추천 이야기 · 데모 목록"
  ],
  "styleNote": [
    "心动风格",
    "Stories for every mood",
    "気分に合う物語",
    "기분에 맞는 이야기"
  ],
  "anytime": [
    "随时",
    "Anytime",
    "いつでも",
    "언제든"
  ],
  "watch": [
    "看",
    "watch",
    "視聴",
    "시청"
  ],
  "devices": [
    "支持跨设备浏览",
    "Browse across devices",
    "デバイスを問わず楽しむ",
    "모든 기기에서 탐색"
  ],
  "timeNote": [
    "把碎片时间",
    "A little time.",
    "短い時間に",
    "짧은 시간에"
  ],
  "sparkNote": [
    "还给心动。",
    "A great story.",
    "大きなときめきを。",
    "큰 설렘을."
  ],
  "removeFavorite": [
    "取消收藏",
    "Remove from list",
    "マイリストから削除",
    "목록에서 삭제"
  ],
  "saveDrama": [
    "收藏短剧",
    "Save drama",
    "作品を保存",
    "드라마 저장"
  ],
  "viewDrama": [
    "查看 {title}",
    "View {title}",
    "{title} を見る",
    "{title} 보기"
  ],
  "checkingLogin": [
    "正在检查登录服务…",
    "Checking sign-in…",
    "ログインを確認中…",
    "로그인 확인 중…"
  ],
  "redirecting": [
    "正在跳转 Google…",
    "Opening Google…",
    "Google に移動中…",
    "Google로 이동 중…"
  ],
  "googleDisabled": [
    "Google 登录暂未启用，请联系站点管理员。",
    "Google sign-in is not available. Please contact the operator.",
    "Google ログインは現在利用できません。",
    "현재 Google 로그인을 사용할 수 없습니다."
  ],
  "loginUnavailable": [
    "暂时无法连接登录服务，请重试。",
    "Unable to reach sign-in. Please try again.",
    "ログインサービスに接続できません。再試行してください。",
    "로그인 서비스에 연결할 수 없습니다. 다시 시도해 주세요."
  ],
  "loginOpenFailed": [
    "无法打开 Google 登录，请重试。",
    "Unable to open Google sign-in. Please try again.",
    "Google ログインを開けません。",
    "Google 로그인을 열 수 없습니다."
  ],
  "sessionReadFailed": [
    "登录状态暂时无法读取，请稍后刷新重试",
    "Unable to check your session. Refresh and try again.",
    "ログイン状態を確認できません。再読み込みしてください。",
    "로그인 상태를 확인할 수 없습니다. 새로고침해 주세요."
  ],
  "personalDataFailed": [
    "已登录，部分个人数据暂时无法加载",
    "Signed in. Some personal data could not be loaded.",
    "ログイン済みですが、一部のデータを読み込めません。",
    "로그인되었습니다. 일부 개인 정보를 불러올 수 없습니다."
  ],
  "favoriteAdded": [
    "已加入我的收藏",
    "Added to your list",
    "マイリストに追加しました",
    "내 목록에 추가했습니다"
  ],
  "favoriteRemoved": [
    "已取消收藏",
    "Removed from your list",
    "保存を解除しました",
    "목록에서 삭제했습니다"
  ],
  "loggedOut": [
    "已退出登录",
    "Logged out",
    "ログアウトしました",
    "로그아웃했습니다"
  ],
  "catalogLoading": [
    "片库加载中，请稍后重试",
    "The catalog is loading. Please try again shortly.",
    "作品を読み込み中です。",
    "목록을 불러오는 중입니다."
  ],
  "loginSuccess": [
    "Google 登录成功，欢迎回来",
    "Signed in with Google. Welcome back.",
    "Google ログインが完了しました。",
    "Google 로그인에 성공했습니다."
  ],
  "google_connection": [
    "本站无法连接 Google 完成验证，请稍后重试。",
    "Unable to reach Google to complete verification. Please try again.",
    "Google に接続できません。もう一度お試しください。",
    "Google 인증을 완료할 수 없습니다. 다시 시도해 주세요."
  ],
  "session_missing": [
    "登录会话已失效，请重新登录。",
    "Your session expired. Please sign in again.",
    "セッションの有効期限が切れました。",
    "세션이 만료되었습니다. 다시 로그인해 주세요."
  ],
  "client_config": [
    "Google 登录配置暂时不可用，请联系管理员。",
    "Google sign-in configuration is unavailable. Contact the operator.",
    "Google ログイン設定が利用できません。",
    "Google 로그인 설정을 사용할 수 없습니다."
  ],
  "access_denied": [
    "Google 授权未完成，请重新授权。",
    "Google authorization was not completed. Please try again.",
    "Google の認証が完了していません。",
    "Google 승인이 완료되지 않았습니다."
  ],
  "user_save_failed": [
    "账户验证已完成，但用户资料保存失败，请重试。",
    "Verified, but your profile could not be saved. Please retry.",
    "認証されましたが、プロフィールを保存できません。",
    "인증되었으나 프로필을 저장할 수 없습니다."
  ],
  "loginFailed": [
    "Google 登录未完成，请重试。",
    "Google sign-in did not complete. Please try again.",
    "Google ログインが完了しませんでした。",
    "Google 로그인이 완료되지 않았습니다."
  ],
  "panelLoading": [
    "正在加载…",
    "Loading…",
    "読み込み中…",
    "불러오는 중…"
  ],
  "panelFailed": [
    "加载失败，请关闭后重试。",
    "Couldn’t load. Close and try again.",
    "読み込めませんでした。閉じてからもう一度お試しください。",
    "불러오지 못했습니다. 닫고 다시 시도하세요."
  ],
  "videoLoading": [
    "正在加载视频…",
    "Loading video…",
    "動画を読み込み中…",
    "영상 불러오는 중…"
  ],
  "loadingEpisode": [
    "正在加载第 {number} 集…",
    "Loading episode {number}…",
    "第{number}話を読み込み中…",
    "{number}화 불러오는 중…"
  ],
  "buffering": [
    "缓冲中…",
    "Buffering…",
    "バッファリング中…",
    "버퍼링 중…"
  ],
  "slowPlayback": [
    "加载时间比平时长一些",
    "This is taking longer than usual.",
    "読み込みに時間がかかっています。",
    "평소보다 로딩이 오래 걸리고 있습니다."
  ],
  "videoFailed": [
    "视频暂时无法加载，请检查网络或重试",
    "Unable to load video. Check your connection or retry.",
    "動画を読み込めません。再試行してください。",
    "영상을 불러올 수 없습니다. 연결을 확인해 주세요."
  ],
  "retryPlayback": [
    "重试播放",
    "Retry playback",
    "再生を再試行",
    "다시 재생"
  ],
  "playFirstEpisode": [
    "播放第 1 集",
    "Play Episode 1",
    "第1話を再生",
    "1화 재생"
  ],
  "playEpisode": [
    "播放第 {count} 集",
    "Play Episode {count}",
    "第{count}話を再生",
    "{count}화 재생"
  ],
  "playAnywhere": [
    "轻触画面任意位置播放",
    "Tap anywhere on the video",
    "画面のどこでもタップして再生",
    "화면 어디든 눌러 재생하세요"
  ],
  "clickToPlay": [
    "点击播放",
    "Tap to play",
    "タップして再生",
    "눌러서 재생"
  ],
  "sampleSource": [
    "示例片源",
    "Sample video",
    "サンプル動画",
    "샘플 영상"
  ],
  "sampleNotice": [
    "当前集使用 Blender 公开示例影片演示播放器，与海报展示的故事不同。",
    "This episode uses a Blender Open Movie sample to demonstrate playback; it is not the story shown on the poster.",
    "このエピソードは再生デモ用の Blender サンプルで、ポスターの作品とは異なります。",
    "이 회차는 재생 데모용 Blender 샘플이며 포스터의 작품과 다릅니다."
  ],
  "requestFailed": [
    "服务请求失败 ({status})",
    "Request failed ({status})",
    "リクエストに失敗しました ({status})",
    "요청 실패 ({status})"
  ],
  "emptyHint": [
    "收藏喜欢的故事，或换个关键词继续探索。",
    "Save a favorite story or explore another genre.",
    "作品を保存するか、別のキーワードで検索してください。",
    "좋아하는 작품을 저장하거나 다른 키워드로 검색해 주세요."
  ],
  "legalRead": [
    "继续前请阅读",
    "Before continuing, read our",
    "続行する前にお読みください",
    "계속하기 전에 확인하세요"
  ],
  "legalAnd": [
    "及",
    "and",
    "と",
    "및"
  ],
  "backHome": [
    "返回首页",
    "Back to home",
    "ホームへ戻る",
    "홈으로 돌아가기"
  ],
  "readPage": [
    "在独立页面阅读",
    "Read on a separate page",
    "専用ページで読む",
    "별도 페이지에서 읽기"
  ],
  "operator": [
    "运营主体",
    "Operator",
    "運営者",
    "운영자"
  ],
  "contact": [
    "联系渠道",
    "Contact",
    "連絡先",
    "문의"
  ],
  "operatorPending": [
    "运营主体尚未配置",
    "Operator details are not configured",
    "運営者情報は未設定です",
    "운영자 정보가 설정되지 않았습니다"
  ],
  "contactPending": [
    "联系渠道尚未配置；上线前需补充实际联系方式。",
    "Contact details are not configured; they must be added before launch.",
    "連絡先は未設定です。公開前に設定が必要です。",
    "연락처가 설정되지 않았습니다. 출시 전에 추가해야 합니다."
  ],
  "privacyRequest": [
    "隐私与数据申请",
    "Privacy and data requests",
    "プライバシーとデータの申請",
    "개인정보 및 데이터 요청"
  ],
  "rightsRequest": [
    "版权投诉",
    "Copyright reports",
    "著作権に関する申立て",
    "저작권 신고"
  ]
}
for (const [key, values] of Object.entries(extraMessages)) {
  locales.forEach((code, index) => { messages[code][key] = values[index] })
}

const taxonomyLabels = {
  '都市': ['City', '都市', '도시'], '悬疑': ['Mystery', 'ミステリー', '미스터리'],
  '甜宠': ['Romance', '甘い恋愛', '로맨스'], '古装': ['Historical', '時代劇', '사극'],
  '逆袭': ['Comeback', '逆転', '역전'], '霸总': ['CEO romance', 'CEO ロマンス', 'CEO 로맨스'],
  '新剧': ['New', '新作', '신작'], '精选': ['Selected', '厳選', '추천'],
  '高甜': ['Sweet', '甘い恋', '달콤함'], '破镜重圆': ['Reunion', '再会', '재회'],
  '反转': ['Plot twists', 'どんでん返し', '반전'], '双向奔赴': ['Mutual love', '両想い', '쌍방향 사랑'],
  '暗恋成真': ['Secret crush', '片思いから', '짝사랑'], '高能甜': ['Sweet moments', '胸キュン', '설렘'],
  '宿命': ['Destiny', '運命', '운명'], '权谋': ['Intrigue', '策略', '책략'],
  '重生': ['Rebirth', '生まれ変わり', '환생'], '爽剧': ['Triumph', '爽快', '통쾌함'],
  '先婚后爱': ['Marriage first', '結婚から始まる恋', '선결혼 후연애'],
  '极限拉扯': ['Tension', '駆け引き', '밀당'], '救赎': ['Redemption', '救い', '구원'],
  '追凶': ['Manhunt', '犯人追跡', '범인 추적'], '年下': ['Younger love', '年下の恋', '연하'],
  '双洁': ['First love', '初恋', '첫사랑']
}

export function useSiteLanguage() {
  const t = (key, params = {}) => {
    const value = messages.en[key] || key
    return brandText(value).replace(/\{(\w+)\}/g, (match, name) => params[name] ?? match)
  }
  // Translate known display labels only; keep the database value for filtering.
  const label = value => value === '全部' ? t('all') : locale.value === 'zh-CN' ? value :
    taxonomyLabels[value]?.[locales.indexOf(locale.value) - 1] || value
  return { locale, languageOptions, t, label }
}
