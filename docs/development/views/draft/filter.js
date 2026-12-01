// Shared parts of the Filter mock-ups: the 14 filters plus "Ohne", slider, panel pieces. Not app code.
'use strict';
// [file key, display name]; filter names are English in every language, only "Original" is translated.
// Thumbnails in ../filter/thumbs are rendered by the real shader on a synthetic image.
const FILTERS = [
  ['none', 'Original'], ['athletic', 'Athletic'], ['strong', 'Strong'], ['sunny', 'Sunny'], ['cold', 'Cold'],
  ['moody', 'Moody'], ['analog', 'Analog'], ['matte', 'Matte'], ['airy', 'Airy'], ['rosy', 'Rosy'],
  ['gritty', 'Gritty'], ['nostalgic', 'Nostalgic'], ['retro', 'Retro'], ['classic', 'Classic'], ['dark', 'Dark'],
];
const SELECTED = 'matte', STRENGTH = 70;
Object.assign(ICON, {
  block: O('<circle cx="12" cy="12" r="9"/><path d="M5.6 5.6l12.8 12.8"/>'),
  check: P('M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z'),
});
const src = (i, k) => `../filter/thumbs/${k}.png`;
const thumb = (i, k) => k === 'none' ? `<span class="fthumb none">${ICON.block}<span class="tick">${ICON.check}</span></span>`
  : `<span class="fthumb"><img src="${src(i, k)}" alt=""><span class="tick">${ICON.check}</span></span>`;
const label = (i, name, on) => `${name}, Filter ${i + 1} von ${FILTERS.length}${on ? ', ausgewählt' : ''}`;
function tile(i) {
  const [k, name] = FILTERS[i], on = k === SELECTED;
  return `<button class="ftile${on ? ' on' : ''}" role="radio" aria-checked="${on}" aria-label="${label(i, name, on)}">${thumb(i, k)}<span>${name}</span></button>`;
}
function slider(val) {
  return `<div class="slider" role="slider" aria-label="Stärke" aria-valuemin="0" aria-valuemax="100" aria-valuenow="${val}" aria-valuetext="${val} Prozent">
    <div class="track"></div><div class="fill" style="left:0;width:${val}%"></div><div class="thumb" style="left:${val}%"></div></div>`;
}
const valueBtn = (val) => `<button class="value" aria-label="Stärke ${val}, doppelt tippen setzt auf 100">${val}</button>`;

const topBar = `<header class="topbar">
  <button class="iconbtn" aria-label="Schließen">${ICON.close}</button><span class="spacer"></span>
  <button class="btn filled">Fertig</button></header>`;
const actions = `<div class="actions">
  <button class="iconbtn" aria-label="Rückgängig">${ICON.undo}</button>
  <button class="iconbtn" aria-label="Wiederholen" disabled>${ICON.redo}</button><span class="spacer"></span>
  <button class="btn text">Vergleichen</button><button class="btn text">Zurücksetzen</button></div>`;
const nav = `<nav class="navbar">
  <button class="navitem"><span class="pill">${ICON.tune}</span>Anpassen</button>
  <button class="navitem on" aria-current="page"><span class="pill">${ICON.filter}</span>Filter</button>
  <button class="navitem"><span class="pill">${ICON.crop}</span>Zuschneiden</button></nav>`;
const canvas = (cls = '') => `<div class="canvas ${cls}"><img class="photo" src="../filter/thumbs/photo-matte-70.jpg" alt="Foto mit Filter Matte, Stärke 70"></div>`;
