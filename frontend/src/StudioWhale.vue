<script setup>
import { createSeededRandom } from 'animejs/utils'

defineProps({ paused: Boolean })
const random = createSeededRandom(47)
const spread = (count, point) => Array.from({ length: count }, (_, i) => point(i)).join('')
const plankton = spread(430, () => 'M' + random(-50, 1650) + ' ' + random(-100, 1000) + 'h.1')
const scales = spread(165, () => 'M' + random(0, 139) + ' ' + random(0, 106) + 'h' + random(0, 2))
const shoals = [110, 75, 45].map((n, layer) => spread(n, i => {
  const a = random(0, 6.29, 2), r = Math.sqrt((i + 1) / n)
  const x = r * Math.cos(a), y = r * Math.sin(a)
  const s = .72 + .34 * Math.sin(i * 8) + layer * .21
  return 'M' + Math.round(220 * x) + ' ' + Math.round(55 * y + 54 * Math.sin(x * 2.5))
    + 'q' + (6*s) + ' ' + (-4*s) + ' ' + (12*s) + ' 0l' + (4*s) + ' ' + (-3*s)
    + 'v' + (6*s) + 'l' + (-4*s) + ' ' + (-3*s) + 'q' + (-6*s) + ' ' + (4*s) + ' ' + (-12*s) + ' 0z'
}))
const stripes = spread(19, i => {
  const t = i / 19
  return 'M'+(156+228*t)+' '+(344+68*Math.pow(t,.56))+'Q'+(192+246*t)+' '+(419+83*t)+' '+(314+231*t)+' '+(478+57*t)
})
</script>

<template>
  <svg class="deep" :class="{ paused }" viewBox="0 0 1600 900" preserveAspectRatio="xMinYMid slice" aria-hidden="true">
    <defs>
      <radialGradient id="pelagic-depth" cx=".301" cy=".03" r=".75" gradientTransform="translate(0 -.01) scale(1 1.25)">
        <stop stop-color="#d1fff0"/><stop offset=".09" stop-color="#4cebd9"/>
        <stop offset=".24" stop-color="#0caac0"/><stop offset=".43" stop-color="#09648d"/>
        <stop offset=".72" stop-color="#082d56"/><stop offset="1" stop-color="#070f2b"/>
      </radialGradient>
      <linearGradient id="pelagic-light" x1="0" y1="0" x2="0" y2="1">
        <stop stop-color="#dffff5" stop-opacity=".94"/><stop offset=".45" stop-color="#58fff2" stop-opacity=".37"/>
        <stop offset="1" stop-color="#26c9f0" stop-opacity="0"/>
      </linearGradient>
      <linearGradient id="pelagic-twilight" x1="0" y1="0" x2="0" y2="1">
        <stop stop-color="#012849" stop-opacity=".62"/><stop offset=".22" stop-color="#1565a6" stop-opacity="0"/>
        <stop offset=".63" stop-color="#012849" stop-opacity="0"/><stop offset="1" stop-color="#050c24"/>
      </linearGradient>
      <radialGradient id="pelagic-halo">
        <stop stop-color="#dfffff"/><stop offset=".08" stop-color="#87fff8" stop-opacity=".91"/>
        <stop offset=".3" stop-color="#20e9ff" stop-opacity=".36"/><stop offset="1" stop-color="#0797ef" stop-opacity="0"/>
      </radialGradient>
      <radialGradient id="pelagic-back" gradientUnits="userSpaceOnUse" cx="393" cy="550" r="310" gradientTransform="translate(-236 0) scale(1.6 1)">
        <stop stop-color="#0a1044"/><stop offset=".4" stop-color="#062657"/>
        <stop offset=".65" stop-color="#04537d"/><stop offset=".87" stop-color="#06aacc"/>
        <stop offset="1" stop-color="#a9fff8"/>
      </radialGradient>
      <linearGradient id="pelagic-side" gradientUnits="userSpaceOnUse" x1="420" y1="292" x2="354" y2="480">
        <stop stop-color="#20b9cb" stop-opacity="0"/><stop offset=".36" stop-color="#0f4c92" stop-opacity=".36"/>
        <stop offset=".71" stop-color="#020e36" stop-opacity=".97"/><stop offset="1" stop-color="#1a408c"/>
      </linearGradient>
      <linearGradient id="pelagic-belly" gradientUnits="userSpaceOnUse" x1="370" y1="376" x2="290" y2="505">
        <stop stop-color="#183673"/><stop offset=".42" stop-color="#458db1"/>
        <stop offset=".7" stop-color="#8ddadb"/><stop offset=".88" stop-color="#509cbf"/>
        <stop offset="1" stop-color="#315d99"/>
      </linearGradient>
      <linearGradient id="pelagic-arm" x1=".31" y1=".51" x2=".62" y2=".24">
        <stop stop-color="#6cffff"/><stop offset=".2" stop-color="#147fbd"/>
        <stop offset=".31" stop-color="#103d8e"/><stop offset=".56" stop-color="#061841"/>
        <stop offset=".88" stop-color="#114d84"/><stop offset="1" stop-color="#1681ad"/>
      </linearGradient>
      <linearGradient id="pelagic-rim" x1="0" x2="0" y1=".2" y2=".8">
        <stop stop-color="#effffc"/><stop offset=".47" stop-color="#50ffef"/><stop offset="1" stop-color="#00a6e3"/>
      </linearGradient>
      <linearGradient id="pelagic-flukes" x1=".27" x2=".79" y1="0" y2=".9">
        <stop stop-color="#27e1e9"/><stop offset=".25" stop-color="#1377ad"/><stop offset=".47" stop-color="#08265e"/>
        <stop offset=".74" stop-color="#061747"/><stop offset="1" stop-color="#148dcc"/>
      </linearGradient>
      <linearGradient id="pelagic-saddle" x1="0" x2="1" y1=".5" y2=".54">
        <stop stop-color="#092255" stop-opacity="0"/>
        <stop offset=".68" stop-color="#06295a" stop-opacity=".82"/>
        <stop offset="1" stop-color="#0b3765"/>
      </linearGradient>
      <linearGradient id="pelagic-shaft" x1="0" y1="0" x2="1" y2=".03">
        <stop stop-color="#05688a"/><stop offset=".08" stop-color="#115772"/>
        <stop offset=".43" stop-color="#043458"/><stop offset="1" stop-color="#031936"/>
      </linearGradient>
      <linearGradient id="pelagic-lamp" x1="0" y1="0" x2="1" y2=".5">
        <stop stop-color="#84faff" stop-opacity="0"/><stop offset="1" stop-color="#b5fffc" stop-opacity=".8"/>
      </linearGradient>
      <pattern id="pelagic-freckles" width="140" height="107" patternUnits="userSpaceOnUse">
        <path :d="scales" stroke-linecap="round" stroke="#a8ffff" stroke-width="1.3"/>
      </pattern>
      <pattern id="pelagic-surface" width="382" height="54" patternUnits="userSpaceOnUse">
        <path fill="#49f9e4" d="M-20 16 Q2 4 34 13 T125 13Q164 9 181 15T241 8Q294-3 322 12T402 13V15Q353 36 307 10Q269 3 232 16T175 19Q148 12 129 16Q57 24 14 14Z M9 41Q50 51 90 43T146 44Q120 42 105 44T9 41M174 47Q207 33 265 42T386 33L375 37Q355 50 285 47T174 47"/>
        <path fill="#dbfffb" d="M14 17Q44 11 75 19L47 16ZM131 38Q165 29 214 39Q165 34 131 38M225 24Q264 13 308 20L275 18ZM331 45Q350 33 379 38L344 40Z"/>
      </pattern>
      <pattern id="pelagic-caustic" width="179" height="57" patternUnits="userSpaceOnUse" patternTransform="rotate(12)">
        <path d="M-2 0Q25 13 55 9T96 7T143 11T184 2 M-6 39Q22 48 50 34T98 30T138 34T190 36 M35 12Q30 26 71 28M98 30Q141 5 154 8M9 42Q14 53 48 57M125 32Q113 50 120 58" fill="none" stroke="#82fffc" stroke-width="2"/>
        <path fill="#dbfff2" d="M17 8Q38 14 71 9Q34 15 52 22ZM92 30Q106 32 137 17L114 29L128 37Z M11 42L39 41L23 44L26 48Z"/>
      </pattern>
      <g id="pelagic-spark">
        <circle r="19" fill="url(#pelagic-halo)"/>
        <path fill="#eaffff" d="M0-9Q1-1 7 0Q0 1 0 9Q-1 0-7 0Q-1-1 0-9Z"/>
      </g>
      <g id="pelagic-column">
        <path fill="url(#pelagic-shaft)" d="M-29 0H34L39 384H-41Z"/>
        <path stroke="#031e43" stroke-width="5" d="M-20 20L-24 376M-8 20L-10 376M5 20L8 376M18 20L23 376"/>
        <path fill="#072945" d="M-43-13L-19-19L42-14V0L36 3V11L26 15V18H-26V16L-36 10V4L-43 1ZM-50 392V377H-43L-38 363H36L41 377H49V392Z"/>
        <path stroke="#099baf" d="M-44-12L-19-18L40-13M-39 1H20M-35 7H6M-32 13H2"/>
      </g>
      <g id="pelagic-gorgonian" fill="none" stroke="currentColor" stroke-linecap="round">
        <path d="M0 0Q-7-35 4-55T11-102M1-47L-20-65L-22-82M-8-57L-36-65L-44-95M-2-29Q13-49 24-49T47-78M12-41L16-64L32-87" stroke-width="6"/>
        <path d="M11-95Q22-102 21-124M13-82L-6-96L-7-109M-22-81L-11-91L-19-109M-22-79L-35-91V-107M-44-93L-59-103L-62-125M-41-84L-39-126M-36-66L-59-70L-71-90M-16-64L-48-108M24-49L29-69L43-82L39-102M31-86L24-97L27-111M38-57L61-61L75-87M43-74L57-98L52-108M46-77L70-98M3-22L37-32L49-50L76-58" stroke-width="2.8"/>
      </g>
      <g id="pelagic-kelp" fill="currentColor">
        <path d="M0 0C-1-28-14-70-5-94Q-9-41 12 0ZM-2 0Q-6-37-23-50Q-42-65-32-99Q-33-73-12-56Q-6-55 4 0ZM1 0 Q14-58 24-64Q32-71 29-111C50-54 10-49 12-2ZM-1 0Q-14-18-35-15Q-53-15-59-55Q-47-25-27-30Q-12-29 0-8ZM6 0Q18-23 26-28Q55-31 54-72Q68-38 42-24Q22-12 15 0Z"/>
        <path d="M0-22Q-26-111 2-156Q-6-115 8-90Z"/>
      </g>
      <g id="pelagic-burst" fill="none" stroke="#baffff" stroke-width="1.2">
        <circle r="8"/><circle cx="5" cy="-23" r="4"/><circle cx="-7" cy="-41" r="2.3"/>
        <circle cx="-9" cy="14" r="2"/><circle cx="12" cy="-53" r="3.2"/><circle cx="11" cy="24" r="2.2"/>
        <path stroke="white" stroke-width="2" d="M-6-2Q-5-6-2-6M2-24l2-2"/>
      </g>
      <path id="pelagic-body" d="M127 309Q129 294 154 287Q157 280 165 283Q176 273 196 274Q201 268 207 271L246 264Q252 258 258 263C332 250 448 267 525 299Q552 308 574 329Q586 341 598 341Q609 341 626 331Q638 328 635 334Q619 345 628 361C675 385 690 423 751 433Q789 440 816 433L805 454L818 476Q781 474 684 490C571 513 457 530 343 482C248 449 128 374 127 309Z"/>
      <clipPath id="pelagic-skin"><use href="#pelagic-body"/></clipPath>
      <path id="pelagic-flipper" d="M378 393C420 398 455 429 481 472Q490 479 490 485Q507 499 513 511Q524 515 533 530Q548 543 551 551Q566 559 574 574Q601 596 608 604Q648 632 658 653C642 665 577 650 544 632Q528 625 521 616Q464 593 423 545Q415 535 414 523Q395 505 393 491Q374 445 378 393Z"/>
      <clipPath id="pelagic-fin"><use href="#pelagic-flipper"/></clipPath>
      <clipPath id="pelagic-front"><rect width="628" height="710"/></clipPath>
      <clipPath id="pelagic-rear"><rect x="627" width="360" height="710"/></clipPath>
      <g id="pelagic-whale">
        <use href="#pelagic-body" fill="url(#pelagic-back)"/>
        <use href="#pelagic-body" fill="url(#pelagic-side)"/>
        <g clip-path="url(#pelagic-skin)">
          <path fill="url(#pelagic-belly)" d="M118 313Q149 351 195 366Q234 381 313 395Q375 421 458 431C561 450 615 502 835 467V544H329L108 359Z"/>
          <path fill="#dffaff" opacity=".38" d="M118 308Q140 350 207 366Q274 392 320 395C227 396 151 361 105 316Z"/>
          <path d="M573 290H851V496H573Z" fill="url(#pelagic-saddle)"/>
          <path d="M672 417Q744 451 807 440Q712 463 672 417Z" fill="#52c9ee" opacity=".32"/>
          <path :d="stripes" stroke="#0c306f" stroke-width="1.8" opacity=".65" fill="none"/>
          <path fill="url(#pelagic-freckles)" opacity=".7" d="M123 269L575 201L816 453Q638 448 558 396Q475 376 351 357Q239 326 199 356Q170 333 125 331ZM134 354Q314 453 385 457L372 495L122 397Z"/>
          <path d="M127 302Q232 251 401 288Q284 266 172 316L204 300Z" fill="#4adedf" opacity=".46"/>
          <path d="M193 331Q346 289 605 383Q370 250 193 331Z" fill="#0e8dbe" opacity=".54"/>
          <path class="caustics" fill="url(#pelagic-caustic)" opacity=".43" d="M52 206L683 235L844 462Q681 413 630 372Q452 317 343 317T34 335Z"/>
          <path d="M165 319Q171 315 174 319Q170 322 165 319 M210 328Q217 326 222 329Q218 331 210 328 M271 335Q285 328 298 336Q287 333 271 335Z" fill="#001b3e" opacity=".84"/>
          <path d="M134 312C179 362 243 378 313 390Q252 391 221 375C173 358 139 338 134 312Z" fill="#051038"/>
          <path d="M134 310Q189 364 267 379L313 390Q234 379 203 363Q159 344 134 310" fill="#14679d"/>
          <path d="M155 344Q187 375 245 384L265 396Q197 372 155 344Z" fill="#f1ffff" opacity=".54"/>
          <g transform="translate(313 391)">
            <path d="M-26-3Q0-9 22 4Q-6 16-26-3" fill="#093061"/>
            <path d="M-23-2Q-2-9 16 4Q-5 11-23-2" fill="#030f26"/>
            <circle r="5" fill="#03b8cf"/><circle r="3.6" fill="#00192c"/><circle cx="-1" cy="-2" r="1.6" fill="white"/>
            <path d="M-19 2Q-3 13 19 5" fill="none" stroke="#76b9ea" stroke-width="1.8"/>
          </g>
          <path fill="#d6ffff" d="M160 290q27-7 33-5q-15 6-33 5M186 298q11-8 23-2l-9 2ZM237 284q25-16 47-9ZM293 281q10-7 17-6L304 282Z"/>
          <path d="M343 349Q460 336 578 386T778 456" fill="none" stroke="#98fcff" stroke-opacity=".87" stroke-width="2.4" stroke-linecap="round" stroke-dasharray="1 14 0 4 0 12 0 25 1 14 0 12"/>
          <path d="M385 347Q483 363 558 402T716 467" fill="none" stroke="#57d4ff" stroke-opacity=".76" stroke-width="1.6" stroke-linecap="round" stroke-dasharray="1 8 0 3 0 6 0 19 1 12 0 9"/>
          <path d="M456 409Q534 466 631 468Q517 470 456 409Z" fill="#3881b1" opacity=".4"/>
          <path d="M514 327Q597 342 667 403Q628 351 514 327Z" fill="#10adc3" opacity=".49"/>
          <path d="M599 359Q650 382 668 407L628 389Z" fill="#45e2eb" opacity=".6"/>
          <path d="M326 400Q355 380 400 407Q374 456 481 505Q408 508 380 463Q366 409 326 400Z" fill="#021033" opacity=".24"/>
          <use href="#pelagic-spark" x="252" y="364" opacity=".47"/>
          <use href="#pelagic-spark" x="396" y="347" opacity=".67"/>
          <use href="#pelagic-spark" x="521" y="369" opacity=".44"/>
          <use href="#pelagic-spark" x="695" y="443" opacity=".56"/>
        </g>
        <path d="M127 309Q129 294 154 287Q157 280 165 283Q176 273 196 274Q201 268 207 271L246 264Q252 258 258 263C332 250 448 267 525 299Q552 308 574 329Q586 341 598 341Q609 341 626 331Q638 328 635 334Q619 345 628 361C675 385 690 423 751 433Q789 440 811 435" fill="none" stroke="url(#pelagic-rim)" stroke-width="2.8"/>
      </g>
    </defs>

    <rect width="1600" height="900" fill="url(#pelagic-depth)"/>
    <ellipse cx="444" cy="56" rx="570" ry="205" fill="url(#pelagic-halo)" opacity=".8"/>
    <g class="ripples">
      <rect x="-100" y="-80" width="1900" height="140" fill="url(#pelagic-surface)" opacity=".44"/>
      <rect x="-100" y="0" width="1900" height="90" fill="url(#pelagic-surface)" transform="scale(1 .57)" opacity=".67"/>
    </g>
    <ellipse cx="407" cy="42" rx="375" ry="210" fill="url(#pelagic-halo)" opacity=".97"/>
    <ellipse cx="407" cy="42" rx="235" ry="97" fill="url(#pelagic-halo)" opacity=".97"/>
    <ellipse cx="736" cy="485" rx="430" ry="323" fill="url(#pelagic-halo)" opacity=".25"/>
    <g class="rays" fill="url(#pelagic-light)">
      <path opacity=".53" d="M360 15L432 9L-154 707L-345 658ZM447 20L476 16L281 875H14ZM526 5H577L902 806L702 836Z"/>
      <path opacity=".7" d="M390 17L407 17L-48 678L-173 708ZM471 6H488L456 862L353 862ZM502 4H516L627 880L541 847Z"/>
      <path opacity=".42" d="M338 26L373 21L-189 449L-310 444ZM436 30H447L135 751L62 734ZM586-8H609L1225 680L1084 753ZM642-8H657L1453 436V527Z"/>
    </g>
    <g class="rays rays-fine" fill="url(#pelagic-light)">
      <path d="M341 39H346L-58 526L-142 568ZM400 32H410L49 750H12ZM429 33H439L169 731H112ZM460 22H462L334 730H308ZM491 32H506L579 707L533 708ZM512 9H521L779 745L735 743ZM537 20H543L990 679L903 708ZM554 20H560L1124 704L988 651Z"/>
    </g>
    <ellipse cx="478" cy="41" rx="595" ry="340" fill="url(#pelagic-halo)" opacity=".46"/>
    <path d="M0 189L70 237L84 282L156 332L191 401L318 550L402 675L515 683L644 634L711 610L828 449L957 365L1058 166L1170 101L1495 90L1600 45V900H0Z" fill="#0b3463" opacity=".29"/>
    <g opacity=".33" fill="#063559">
      <path d="M646 695V484Q667 460 685 463L689 422Q710 400 788 396L884 359L917 388L902 701H862V515Q824 400 736 453Q684 466 687 556V715Z"/>
      <use href="#pelagic-column" transform="translate(671 470) scale(.49 .7)"/>
      <use href="#pelagic-column" transform="translate(561 574) scale(.39 .63)"/>
      <use href="#pelagic-column" transform="translate(293 595) scale(.5 .7)"/>
      <use href="#pelagic-column" transform="translate(234 523) scale(.45 .7)"/>
    </g>
    <g opacity=".59">
      <path fill="#061d42" d="M915 413L932 298L1002 258L1016 268L1035 246L1111 238L1120 251L1160 254L1236 311L1299 415L1148 430Q1133 344 1064 328Q1002 340 971 412Z"/>
      <path stroke="#17809c" stroke-width="3" fill="none" d="M933 303L1000 263L1019 274L1037 250L1086 243M957 410Q997 333 1060 313Q1123 322 1160 407"/>
      <path stroke="#062747" stroke-width="8" fill="none" d="M975 358L937 332M1014 328L996 279M1060 312L1063 246M1117 334L1147 273M1165 383L1216 352"/>
      <path fill="#051b37" d="M1377 166Q1110 116 1064 257L1101 284Q1146 183 1334 213L1423 282Z"/>
      <use href="#pelagic-column" transform="translate(943 424) scale(.87 .96)"/>
      <use href="#pelagic-column" transform="translate(1167 429) scale(.81 1)"/>
      <use href="#pelagic-column" transform="translate(1453 264) scale(1.6)"/>
      <use href="#pelagic-column" transform="translate(1544 178) scale(1.9)"/>
    </g>
    <ellipse cx="466" cy="681" rx="540" ry="188" opacity=".29" fill="url(#pelagic-halo)"/>
    <path d="M0 286L20 306L33 339L37 362L49 364L54 399L113 411L89 432L121 488L144 531L164 532L175 571L185 573L256 605L282 640L345 647L373 676L405 690L439 697L505 712L576 667L646 672L694 659L736 644L797 647L823 619L856 613L881 554L918 547L1044 530L1153 558L1492 350L1600 330V900H0Z" fill="#082348" opacity=".64"/>
    <ellipse cx="610" cy="508" rx="500" ry="320" fill="url(#pelagic-halo)" opacity=".29"/>
    <ellipse cx="802" cy="425" rx="218" ry="211" fill="url(#pelagic-halo)" opacity=".19"/>
    <g fill="#10335d" opacity=".65" class="school distant">
      <path :d="shoals[0]" transform="translate(779 184) scale(.8 .59) rotate(1)"/>
      <path :d="shoals[0]" transform="translate(1370 525) scale(-.9 .65)"/>
    </g>
    <path class="dust" :d="plankton" stroke-linecap="round" stroke="#acffff" stroke-width="2.7" opacity=".66"/>
    <g class="levitate">
      <g class="far-fin">
        <path fill="#061d51" d="M306 409Q328 521 269 599Q302 612 338 558L355 545Q368 508 387 472Z"/>
        <path fill="#1684a4" d="M268 598Q314 536 314 497Q339 523 281 591Q309 590 335 554Q303 603 268 598"/>
        <path fill="none" stroke="#82f6ff" d="M272 599Q300 609 338 558L355 545Q365 525 373 500"/>
      </g>
      <g class="peduncle">
        <g class="flukes">
          <path fill="url(#pelagic-flukes)" stroke="url(#pelagic-rim)" d="M766 449Q806 445 824 401Q842 362 916 335Q895 354 888 387Q882 413 870 419Q850 449 827 454C884 450 917 481 949 525Q936 520 902 520Q875 519 861 513Q824 508 807 487L779 469Z"/>
          <path fill="#b6eaf4" opacity=".55" d="M816 473Q862 460 920 513Q882 503 874 508Q854 510 825 484Z"/>
          <ellipse cx="801" cy="454" rx="30" ry="15" fill="#092855" opacity=".84"/>
          <path fill="url(#pelagic-freckles)" d="M801 462Q817 436 833 404L902 351L881 400L847 451L816 462Q891 460 939 519L873 513Z"/>
        </g>
        <g clip-path="url(#pelagic-rear)"><use href="#pelagic-whale"/></g>
      </g>
      <g clip-path="url(#pelagic-front)"><use href="#pelagic-whale"/></g>
      <g class="near-fin">
        <use href="#pelagic-flipper" fill="url(#pelagic-arm)"/>
        <g clip-path="url(#pelagic-fin)">
          <use href="#pelagic-flipper" fill="url(#pelagic-freckles)" opacity=".65"/>
          <path fill="#68e4ff" opacity=".67" d="M366 401Q414 433 434 486T496 577L518 594L547 603L556 616L587 621Q629 627 663 658Q563 624 461 593L390 488Z"/>
          <path d="M391 418Q434 469 458 515T562 615Q487 573 448 506T391 418" fill="#e6fff8" opacity=".62"/>
          <path d="M414 407Q469 502 554 566T673 655L692 702L726 465L547 370Z" fill="url(#pelagic-caustic)" opacity=".32"/>
        </g>
        <path d="M388 397Q437 417 479 470M490 485Q507 499 513 511M551 551Q566 559 574 574M608 604Q648 632 658 653" fill="none" stroke="#90ffff" stroke-width="1.9"/>
      </g>
    </g>
    <g fill="#71ebff" class="school near">
      <path :d="shoals[1]" transform="translate(231 571) scale(.75 .57) rotate(-20)" opacity=".65"/>
      <path :d="shoals[2]" transform="translate(814 541) scale(.5 .48)" opacity=".55"/>
    </g>
    <g transform="translate(20 -18)">
    <g class="diver">
      <path fill="url(#pelagic-lamp)" d="M516 475L703 620L495 543Z" opacity=".59"/>
      <g fill="#041632" stroke="#8eefff" stroke-width=".95">
        <path d="M703 617L718 615Q715 608 722 605Q732 606 728 617L744 634L726 641L719 624L711 622L706 624Z"/>
        <path d="M727 618L735 613L748 627L742 632Z"/>
        <path d="M736 628L760 634L768 644L785 644L772 652L752 641L739 642Z"/>
        <path d="M734 635L745 653L763 651L780 662L760 659L742 662L728 641Z"/>
      </g>
      <path d="M708 615L695 588L671 587L682 583L704 596Z" fill="#83ffff" opacity=".32"/>
      <circle cx="703" cy="620" r="41" fill="url(#pelagic-halo)"/>
      <circle cx="703" cy="620" r="2" fill="#eaffff"/>
    </g>
    </g>
    <g class="bubbles">
      <use href="#pelagic-burst" x="136" y="265"/><use href="#pelagic-burst" x="726" y="538"/>
      <use href="#pelagic-burst" x="975" y="481"/><use href="#pelagic-burst" x="38" y="529"/>
    </g>
    <g class="bubbles slow" opacity=".72">
      <use href="#pelagic-burst" x="163" y="389"/><use href="#pelagic-burst" x="744" y="484"/>
      <use href="#pelagic-burst" x="939" y="625"/><use href="#pelagic-burst" x="1231" y="114"/>
    </g>
    <path fill="#092448" d="M0 506L88 609L221 648L322 726L410 756L571 764L664 752L755 679L834 668L975 598L1088 634L1322 535L1471 501L1600 471V900H0Z"/>
    <path d="M0 561L112 661L181 683L274 734L347 796L452 784L582 787L732 753L966 624L1142 610L1600 542V900H0Z" fill="url(#pelagic-surface)" opacity=".16"/>
    <g color="#082d50">
      <use href="#pelagic-gorgonian" transform="translate(97 649) rotate(-18)"/>
      <use href="#pelagic-gorgonian" transform="translate(275 737) rotate(5) scale(.78)"/>
      <use href="#pelagic-gorgonian" transform="translate(780 703) scale(.85)"/>
      <use href="#pelagic-gorgonian" transform="translate(955 631) rotate(4) scale(1.19)"/>
    </g>
    <rect width="1600" height="900" fill="url(#pelagic-twilight)"/>
    <ellipse cx="441" cy="36" rx="342" ry="235" fill="url(#pelagic-halo)" opacity=".43"/>
    <ellipse cx="415" cy="704" rx="305" ry="197" fill="url(#pelagic-halo)" opacity=".20"/>
    <g color="#081331">
      <use href="#pelagic-gorgonian" transform="translate(115 755) scale(1.15)"/>
      <use href="#pelagic-gorgonian" transform="translate(1440 643) rotate(-16) scale(1.7)"/>
      <use href="#pelagic-gorgonian" transform="translate(1519 685) rotate(19) scale(1.4)"/>
    </g>
    <g class="sway" color="#0b1f47">
      <use href="#pelagic-kelp" transform="translate(91 677) rotate(-5) scale(1.2)"/>
      <use href="#pelagic-kelp" transform="translate(160 727) rotate(-14) scale(.68)"/>
      <use href="#pelagic-kelp" transform="translate(981 694) rotate(5) scale(1.36)"/>
      <use href="#pelagic-kelp" transform="translate(854 741) rotate(-8) scale(.45)"/>
      <use href="#pelagic-kelp" transform="translate(1600 696) rotate(-5) scale(2.2)"/>
    </g>
    <g class="sway" color="#192862">
      <use href="#pelagic-gorgonian" transform="translate(867 759) rotate(-5) scale(1.02)"/>
      <use href="#pelagic-gorgonian" transform="translate(207 767) rotate(20) scale(.89)"/>
    </g>
    <path fill="#060e28" d="M0 605L48 633L70 656L87 701L101 703L103 730L154 712L203 717L224 742L259 757L265 781L295 815L351 827L395 819L406 855L523 857L586 836L652 842L673 810L725 792L743 764L762 758L792 707L844 718L859 699L908 699L935 673L940 648L964 652L998 615L1033 630L1125 671L1578 561L1600 618V900H0Z"/>
    <g color="#060c22">
      <use href="#pelagic-kelp" transform="translate(30 768) rotate(22) scale(1.8)"/>
      <use href="#pelagic-kelp" transform="translate(915 823) rotate(-19) scale(1.44)"/>
      <use href="#pelagic-kelp" transform="translate(1466 744) rotate(16) scale(1.48)"/>
    </g>
    <g class="dust fast">
      <path :d="plankton" stroke-linecap="round" stroke="#86ffff" stroke-width="3.2" transform="translate(45 12)" opacity=".56"/>
      <use v-for="i in 13" :key="i" href="#pelagic-spark" :x="(i * 941) % 1591" :y="(i * 229) % 870" :opacity="(i%5)*.15+.3"/>
    </g>
  </svg>
</template>

<style scoped>
.deep { display:block; width:100%; height:100%; pointer-events:none; overflow:hidden; background:#060e28 }
.levitate { transform-origin:412px 421px; animation:cruise 9s ease-in-out infinite }
.peduncle { transform-origin:627px 440px; animation:undulate 5s infinite ease-in-out }
.flukes { transform-origin:808px 454px; animation:beat 5s -.66s ease-in-out infinite }
.near-fin { transform-origin:378px 395px; animation:steer 7s ease-in-out infinite alternate }
.far-fin { transform-origin:329px 431px; animation:steer 5s -3s ease-in-out infinite alternate-reverse }
.caustics,.ripples { animation:glimmer 8s ease-in-out infinite alternate; animation-play-state:var(--water-flow,running) }
.rays { transform-origin:476px 40px; animation:sunbeams 6s ease-in-out infinite alternate }
.rays-fine { animation-direction:alternate-reverse; animation-duration:8s; fill-opacity:.49 }
.school { animation:sweep 20s ease-in-out infinite alternate }
.school.near { animation-duration:13s }
.dust { animation:rise 16s ease-in-out infinite alternate }
.dust.fast { animation-duration:11s; animation-delay:-4s }
.bubbles { animation:surfacing 9s linear infinite }
.bubbles.slow { animation-duration:12s; animation-delay:-7s }
.diver{ animation:float 6s ease-in-out infinite alternate-reverse; transform-origin:736px 634px }
.sway { transform-origin:405px 774px; animation:sway 7s ease-in-out infinite alternate }
.paused { --water-flow:paused }
.paused * { animation-play-state:paused }
@keyframes cruise {
  0%,100%{ transform:translate(-7px,-7px) rotate(-1deg) }
  38%{ transform:translate(23px,22px) rotate(2deg) }
  73%{ transform:translate(39px,-16px) rotate(-2deg) }
}
@keyframes undulate { 0%,100%{transform:skewY(-9deg)} 50%{transform:skewY(12deg)} }
@keyframes beat { 0%,100%{transform:rotate(-21deg) scaleY(.87)} 50%{transform:rotate(18deg) scaleY(1.13)} }
@keyframes steer { from{transform:rotate(-9deg)} to{transform:rotate(10deg) scaleY(.93)} }
@keyframes glimmer { from{transform:translate(-28px,-5px)} to{transform:translate(49px,9px)} }
@keyframes sunbeams { from{transform:skewX(-3deg);opacity:.46} to{transform:skewX(4deg);opacity:.81} }
@keyframes sweep { from{transform:translate(68px,3px)} to{transform:translate(-122px,-31px)} }
@keyframes rise { to{transform:translate(87px,-59px)} }
@keyframes surfacing {
  0%{transform:translate(0,137px);opacity:0}
  20%{opacity:.63}
  69%{opacity:.54}
  100%{transform:translate(19px,-141px);opacity:0}
}
@keyframes float { from{transform:translate(-18px,-16px) rotate(-5deg)} to{transform:translate(8px,9px) rotate(11deg)} }
@keyframes sway { from{transform:skewX(3deg)} to{transform:skewX(-6deg)} }
@media(prefers-reduced-motion:reduce){ .deep{--water-flow:paused} .deep * { animation:none!important } }
</style>
