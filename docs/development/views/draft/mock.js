// Shared parts of the M0 mock-ups: synthetic photos and icons. Not app code.
'use strict';
let sceneId = 0;

// A synthetic harbour photo; palettes vary it. ratio 'land' (4:3) or 'square'.
function scene(p = {}, ratio = 'land', filter = '') {
  const c = Object.assign({
    sky1: '#5b86b8', sky2: '#f2c48d', sun: '#fff1c9', hill: '#6f7f8f', city: '#3d4652',
    water1: '#c79a6a', water2: '#2f4a63', pier: '#1d2228', light: '#ffd27a',
  }, p);
  const id = 's' + (++sceneId);
  const w = 400, h = ratio === 'square' ? 400 : 300, hz = h * 0.58;
  let city = '';
  let x = 0, seed = (p.seed || 7);
  while (x < w) {
    seed = (seed * 9301 + 49297) % 233280;
    const bw = 14 + (seed % 26), bh = 18 + (seed % 64);
    city += `<rect x="${x}" y="${hz - bh}" width="${bw}" height="${bh}" fill="${c.city}"/>`;
    if (seed % 3 === 0) city += `<rect x="${x + 4}" y="${hz - bh + 6}" width="3" height="3" fill="${c.light}"/>`;
    x += bw + 2;
  }
  const crane = `<path d="M300 ${hz - 70}v70M300 ${hz - 70}h70M300 ${hz - 70}l-24 14M352 ${hz - 70}v22" stroke="${c.city}" stroke-width="4" fill="none"/>`;
  let ripples = '';
  for (let i = 0; i < 14; i++) {
    const y = hz + 8 + i * (h - hz) / 15, len = 20 + (i * 37) % 60, xx = (i * 83) % 320;
    ripples += `<rect x="${xx}" y="${y}" width="${len}" height="1.5" fill="${c.sun}" opacity="${0.15 + (i % 3) * 0.08}"/>`;
  }
  return `<svg class="photo" viewBox="0 0 ${w} ${h}" preserveAspectRatio="xMidYMid meet" role="img" aria-label="Foto">
  <defs><linearGradient id="${id}a" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${c.sky1}"/><stop offset="1" stop-color="${c.sky2}"/></linearGradient>
  <linearGradient id="${id}b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${c.water1}"/><stop offset="1" stop-color="${c.water2}"/></linearGradient>
  <radialGradient id="${id}c"><stop offset="0" stop-color="${c.sun}"/><stop offset=".25" stop-color="${c.sun}" stop-opacity=".9"/><stop offset="1" stop-color="${c.sun}" stop-opacity="0"/></radialGradient></defs>
  <g style="filter:${filter}">
  <rect width="${w}" height="${hz}" fill="url(#${id}a)"/>
  <circle cx="${w * 0.68}" cy="${hz - 34}" r="70" fill="url(#${id}c)"/>
  <path d="M0 ${hz - 30} Q80 ${hz - 60} 160 ${hz - 34} T320 ${hz - 40} T400 ${hz - 28} V${hz} H0z" fill="${c.hill}" opacity=".7"/>
  ${city}${crane}
  <rect y="${hz}" width="${w}" height="${h - hz}" fill="url(#${id}b)"/>${ripples}
  <path d="M0 ${h} L0 ${h - 40} L150 ${h - 70} L170 ${h - 62} L40 ${h}z" fill="${c.pier}"/>
  <rect x="122" y="${h - 112}" width="4" height="46" fill="${c.pier}"/>
  </g></svg>`;
}

const PALETTES = [
  {},
  { sky1: '#2c3e66', sky2: '#d9786a', sun: '#ffc9a3', water1: '#b0645c', water2: '#1b2440', seed: 11 },
  { sky1: '#8fc3e8', sky2: '#e6f1f7', sun: '#ffffff', hill: '#7a9a6b', city: '#55606b', water1: '#9cc3d8', water2: '#3d6e8c', seed: 3 },
  { sky1: '#4d4d55', sky2: '#a7a39a', sun: '#d9d4c7', hill: '#5a5a5f', city: '#2b2b30', water1: '#8f8b82', water2: '#33343a', light: '#d9d4c7', seed: 19 },
  { sky1: '#0e1a33', sky2: '#3b4a74', sun: '#c8d4ff', hill: '#26304a', city: '#0b0f1a', water1: '#3b4a74', water2: '#0b1022', light: '#ffcf6b', seed: 23 },
  { sky1: '#e9a15b', sky2: '#fbe3b8', sun: '#fff8e5', hill: '#a77a52', city: '#6b4a34', water1: '#e7b47b', water2: '#7a4d34', seed: 5 },
];

// Icons: Material paths where known, simple outlines otherwise.
const P = (d) => `<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="${d}"/></svg>`;
const O = (inner) => `<svg class="i o" viewBox="0 0 24 24" aria-hidden="true">${inner}</svg>`;
const ICON = {
  close: P('M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z'),
  undo: P('M12.5 8c-2.65 0-5.05.99-6.9 2.6L2 7v9h9l-3.62-3.62c1.39-1.16 3.16-1.88 5.12-1.88 3.54 0 6.55 2.31 7.6 5.5l2.37-.78C21.08 11.03 17.15 8 12.5 8z'),
  redo: P('M18.4 10.6C16.55 8.99 14.15 8 11.5 8c-4.65 0-8.58 3.03-9.96 7.22L3.9 16c1.05-3.19 4.05-5.5 7.6-5.5 1.95 0 3.73.72 5.12 1.88L13 16h9V7l-3.6 3.6z'),
  compare: P('M10 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h5v2h2V1h-2v2zm0 15H5l5-6v6zm9-15h-5v2h5v13l-5-6v9h5c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z'),
  tune: P('M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z'),
  filter: P('M19.02 10v9H5V5h9V3H5.02c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2v-9h-2zM17 10l.94-2.06L20 7l-2.06-.94L17 4l-.94 2.06L14 7l2.06.94zm-3.75.75L12 8l-1.25 2.75L8 12l2.75 1.25L12 16l1.25-2.75L16 12z'),
  crop: P('M17 15h2V7c0-1.1-.9-2-2-2H9v2h8v8zM7 17V1H5v4H1v2h4v10c0 1.1.9 2 2 2h10v4h2v-4h4v-2H7z'),
  add: P('M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z'),
  remove: P('M19 13H5v-2h14v2z'),
  photo: P('M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zM8.5 13.5l2.5 3.01L14.5 12l4.5 6H5l3.5-4.5z'),
  folder: P('M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm0 12H4V8h16v10z'),
  settings: P('M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58a.49.49 0 0 0 .12-.61l-1.92-3.32a.49.49 0 0 0-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54a.48.48 0 0 0-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96a.49.49 0 0 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58a.49.49 0 0 0-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6A3.6 3.6 0 1 1 12 8.4a3.6 3.6 0 0 1 0 7.2z'),
  // tools
  auto: P('M7.5 5.6 10 7 8.6 4.5 10 2 7.5 3.4 5 2l1.4 2.5L5 7zm12 9.8L17 14l1.4 2.5L17 19l2.5-1.4L22 19l-1.4-2.5L22 14zM22 2l-2.5 1.4L17 2l1.4 2.5L17 7l2.5-1.4L22 7l-1.4-2.5zm-7.63 5.29a1 1 0 0 0-1.41 0L1.29 18.96a1 1 0 0 0 0 1.41l2.34 2.34a1 1 0 0 0 1.41 0L16.7 11.05a1 1 0 0 0 0-1.41l-2.33-2.35zm-1.03 5.49-2.12-2.12 2.44-2.44 2.12 2.12-2.44 2.44z'),
  belichtung: P('M15 17v2h2v-2h2v-2h-2v-2h-2v2h-2v2h2zm5-15H4c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zM5 5h6v2H5V5zm15 15H4L20 4v16z'),
  brillanz: O('<circle cx="12" cy="12" r="4"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1 7 17M17 7l2.1-2.1"/>'),
  glanzlichter: O('<circle cx="12" cy="12" r="8"/><path d="M4 12a8 8 0 0 1 16 0z" fill="currentColor"/>'),
  schatten: O('<circle cx="12" cy="12" r="8"/><path d="M4 12h16a8 8 0 0 1-16 0z" fill="currentColor"/>'),
  kontrast: P('M12 22c5.52 0 10-4.48 10-10S17.52 2 12 2 2 6.48 2 12s4.48 10 10 10zm1-17.93c3.94.49 7 3.85 7 7.93s-3.06 7.44-7 7.93V4.07z'),
  helligkeit: P('M20 15.31 23.31 12 20 8.69V4h-4.69L12 .69 8.69 4H4v4.69L.69 12 4 15.31V20h4.69L12 23.31 15.31 20H20v-4.69zM12 18V6c3.31 0 6 2.69 6 6s-2.69 6-6 6z'),
  schwarzpunkt: O('<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="3.5" fill="currentColor"/>'),
  saettigung: O('<path d="M12 3s-6 6.5-6 11a6 6 0 0 0 12 0c0-4.5-6-11-6-11z" fill="currentColor"/>'),
  lebendigkeit: O('<path d="M12 3s-6 6.5-6 11a6 6 0 0 0 12 0c0-4.5-6-11-6-11z"/><path d="M12 9v11a6 6 0 0 0 6-6c0-1.5-.7-3.2-1.6-4.7z" fill="currentColor"/>'),
  waerme: O('<path d="M14 14.8V5a2 2 0 0 0-4 0v9.8a4 4 0 1 0 4 0z"/><circle cx="12" cy="17.5" r="1.5" fill="currentColor"/>'),
  farbton: O('<circle cx="12" cy="12" r="8"/><path d="M12 4v16M12 4a8 8 0 0 1 0 16" fill="currentColor"/>'),
  schaerfe: O('<path d="M12 4 21 20H3z"/>'),
  klarheit: O('<path d="M12 3 21 12 12 21 3 12z"/><path d="M12 8 16 12 12 16 8 12z"/>'),
  rauschen: O('<circle cx="6" cy="6" r="1" fill="currentColor"/><circle cx="12" cy="6" r="1" fill="currentColor"/><circle cx="18" cy="6" r="1" fill="currentColor"/><circle cx="9" cy="12" r="1" fill="currentColor"/><circle cx="15" cy="12" r="1" fill="currentColor"/><circle cx="6" cy="18" r="1" fill="currentColor"/><circle cx="12" cy="18" r="1" fill="currentColor"/><circle cx="18" cy="18" r="1" fill="currentColor"/>'),
  vignette: O('<rect x="3" y="5" width="18" height="14" rx="2"/><ellipse cx="12" cy="12" rx="5.5" ry="4"/>'),
};

// Adjust tools in carousel order (PLAN.md 4.3) with the values of the mock state.
const TOOLS = [
  ['auto', 'Auto', null], ['belichtung', 'Belichtung', 26], ['brillanz', 'Brillanz', 12],
  ['glanzlichter', 'Glanzlichter', -30], ['schatten', 'Schatten', 18], ['kontrast', 'Kontrast', 0],
  ['helligkeit', 'Helligkeit', 0], ['schwarzpunkt', 'Schwarzpunkt', 0], ['saettigung', 'Sättigung', 0],
  ['lebendigkeit', 'Lebendigkeit', 15], ['waerme', 'Wärme', 0], ['farbton', 'Farbton', 0],
  ['schaerfe', 'Schärfe', 0], ['klarheit', 'Klarheit', 0], ['rauschen', 'Rauschen', 0], ['vignette', 'Vignette', 0],
];
const fmt = (v) => v > 0 ? '+' + v : v < 0 ? '−' + Math.abs(v) : '0';
