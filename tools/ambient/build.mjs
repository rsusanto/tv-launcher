// Builds the live wallpaper's data: data/space.json, data/places.json and data/films.json.
// Run daily by .github/workflows/ambient.yml; locally: node tools/ambient/build.mjs [out-dir]
// Node 24+, no dependencies. TMDB_API_KEY in the environment for films (skipped without it).
//
// Each file is a pool, {updated, slides: [{kind, label, title, text, meta, image}]}, and the TV picks
// the day's slides from it by its own date (Ambient.java). Images stay where they are published
// (NASA, Bing, TMDB): only these small files live in the repo. A set whose source fails keeps its
// last file, and a file is only rewritten when its slides changed, so quiet days make no commit.
//
// Every slide must be safe for young children: battles and monsters are fine, revealing
// or suggestive content is not. Space is a hand-checked list; places are Bing's homepage photos;
// films follow the rules above COLLECTIONS.

import { readFile, writeFile, mkdir } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const OUT = process.argv[2] || join(HERE, '..', '..', 'data');
const UA = { 'User-Agent': 'tv-launcher data builder (github.com/rsusanto/tv-launcher)' };
// Space pictures must fill a 1920 x 1080 screen stretched at most 1.25x (sharp photos still look sharp;
// more looks soft): a whole slide is shown screen-high; any other is cropped to 16:9 to fill the width.
const SCREEN_W = 1920, SCREEN_H = 1080, SLACK = 0.8;
const MAX_ORIG_BYTES = 4e6; // the TVs download every picture

// Runs from the last line of this file, once every constant below is defined.
async function main() {
  const sets = { space: spaceSlides, places: placeSlides, films: filmSlides };
  await mkdir(OUT, { recursive: true });
  let failed = 0;
  for (const [name, build] of Object.entries(sets)) {
    const file = join(OUT, `${name}.json`);
    const old = await readFile(file, 'utf8').then(JSON.parse).catch(() => null);
    try {
      const slides = await build(old ? old.slides : []);
      if (!slides.length) throw new Error('no slides');
      if (old && JSON.stringify(old.slides) === JSON.stringify(slides)) {
        console.log(`${name}: unchanged (${slides.length})`);
        continue;
      }
      await writeFile(file, JSON.stringify({ updated: new Date().toISOString(), slides }, null, 1) + '\n');
      console.log(`${name}: ${slides.length} slides`);
    } catch (e) {
      failed++;
      console.log(`${name}: kept the last file (${e.message})`);
    }
  }
  if (failed === Object.keys(sets).length) process.exit(1);
}

// ------------------------------------------------------------------ space: the solar system

// Hand-picked NASA photos (space.json next to this file): planets, moons, comets, the Sun, and aurora
// and atmosphere seen from orbit. Public domain, no key. Each id is resolved to a JPEG big enough for a
// full-HD screen without stretching (see nasaImage); ids NASA no longer serves, or only has small, are
// left out. Grain can't be measured this way: check new night shots by eye at full size.
async function spaceSlides() {
  const list = JSON.parse(await readFile(join(HERE, 'space.json'), 'utf8'));
  const out = [];
  for (const p of list) {
    const image = await nasaImage(p.id, !!p.whole).catch(() => null);
    if (!image) {
      console.log(`  space: ${p.id} not found or too small, skipped`);
      continue;
    }
    // whole: a planet, moon or the Sun with black around it, shown whole instead of filling the screen
    out.push({ kind: 'space', label: p.label, title: p.title, text: p.text, meta: p.meta || [], image,
      ...(p.whole ? { whole: true } : {}) });
  }
  return mix(out);
}

/** Takes one from each subject in turn (JUPITER, SATURN, AURORA, …), so each day's six vary. */
function mix(slides) {
  const groups = new Map();
  for (const s of slides) {
    const key = s.label.split(' · ')[0];
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(s);
  }
  const out = [];
  for (let round = 0; out.length < slides.length; round++) {
    for (const g of groups.values()) if (g[round]) out.push(g[round]);
  }
  return out;
}

async function nasaImage(id, whole) {
  const d = await json(`https://images-api.nasa.gov/asset/${encodeURIComponent(id)}`);
  const hrefs = d.collection.items.map((i) => encodeURI(decodeURI(i.href.replace(/^http:/, 'https:'))));
  // ~large is at most 1920 px on its longer side; ~orig is the full picture, sometimes tens of megabytes.
  for (const size of ['~large.jpg', '~orig.jpg']) {
    const url = hrefs.find((x) => x.endsWith(size));
    if (!url) continue;
    const info = await jpegInfo(url).catch(() => null);
    if (!info || (size === '~orig.jpg' && info.bytes > MAX_ORIG_BYTES)) continue;
    const { w, h } = info;
    const shownW = Math.min(w, h * SCREEN_W / SCREEN_H); // after a 16:9 crop
    const fits = whole ? h >= SCREEN_H * SLACK : shownW >= SCREEN_W * SLACK;
    if (fits) return url;
  }
  return null;
}

/** A JPEG's pixel size from its first bytes (the SOF marker), and its length in bytes. */
async function jpegInfo(url) {
  const res = await fetch(url, { headers: { ...UA, Range: 'bytes=0-131071' } });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const total = Number((res.headers.get('content-range') || '').split('/')[1] || res.headers.get('content-length'));
  const b = new Uint8Array(await res.arrayBuffer());
  for (let i = 2; i + 9 < b.length;) {
    if (b[i] !== 0xff) { i++; continue; }
    const m = b[i + 1];
    if (m >= 0xc0 && m <= 0xcf && m !== 0xc4 && m !== 0xc8 && m !== 0xcc) {
      return { h: (b[i + 5] << 8) | b[i + 6], w: (b[i + 7] << 8) | b[i + 8], bytes: total };
    }
    i += 2 + ((b[i + 2] << 8) | b[i + 3]);
  }
  throw new Error('no JPEG size found');
}

// ------------------------------------------------------------------ places: Bing's daily photos

// Bing's homepage photos (landscapes, landmarks, animals): polished and darkish, no key. Bing only
// keeps about 15 days, so the pool keeps older ones too, newest first, up to 60.
async function placeSlides(previous) {
  const seen = new Set();
  const fresh = [];
  for (const idx of [0, 7]) {
    const d = await json(`https://www.bing.com/HPImageArchive.aspx?format=js&idx=${idx}&n=8&mkt=en-US`);
    for (const i of d.images || []) {
      if (seen.has(i.startdate) || !i.urlbase) continue;
      seen.add(i.startdate);
      // "Butte at sunset, Face Canyon, Lake Powell, Utah (© Jeff Foott/Minden)"
      const m = (i.copyright || '').match(/^(.*?)\s*\(©\s*(.*)\)\s*$/);
      fresh.push({
        kind: 'place',
        label: 'AROUND THE WORLD',
        title: i.title || (m ? m[1] : ''),
        text: m ? m[1] : i.copyright || '',
        meta: m ? [`© ${m[2]}`] : [], // the photographer / agency, as Bing credits it
        image: `https://www.bing.com${i.urlbase}_1920x1080.jpg`,
      });
    }
  }
  if (!fresh.length) throw new Error('no Bing photos');
  const images = new Set(fresh.map((s) => s.image));
  return [...fresh, ...previous.filter((s) => s.kind === 'place' && !images.has(s.image))].slice(0, 60);
}

// ------------------------------------------------------------------ films: family-safe, from TMDB

// Safe for young children: battles and monsters are fine, revealing or suggestive content is not. So:
//   - family and animated films rated G or PG in the US (TMDB's discover, adult titles excluded), and
//   - PG-13 only from the hand-picked COLLECTIONS below (Star Wars and the like), never by rating alone,
//     since a PG-13 rating can mean suggestive content.
//   - BLOCKED lists TMDB movie ids never to show; add one here if a film turns out unsuitable.
const COLLECTIONS = {
  10: 'Star Wars',
  328: 'Jurassic Park',
  1241: 'Harry Potter',
  119: 'The Lord of the Rings',
  121938: 'The Hobbit',
  86311: 'The Avengers',
  264: 'Back to the Future',
  84: 'Indiana Jones',
};
const BLOCKED = new Set([]);
const IMG = 'https://image.tmdb.org/t/p/w1280'; // the TVs are 720p

async function filmSlides() {
  if (!process.env.TMDB_API_KEY) throw new Error('TMDB_API_KEY not set');
  const today = new Date().toISOString().slice(0, 10);
  const { pool, allowlisted } = await filmPool(today);
  const out = [];
  for (const id of pool) {
    const f = await readFilm(id).catch(() => null);
    if (!f || !f.image) continue;
    // TMDB's "PG or lower" search also lets in films with no US rating (NR): outside the allowlisted
    // collections, only a real G or PG rating counts.
    if (!allowlisted.has(id) && f.rating !== 'G' && f.rating !== 'PG') continue;
    out.push({
      kind: 'film',
      label: f.year ? `FILMS · ${f.year}` : 'FILMS',
      title: f.title,
      text: shorten(f.overview, 170),
      // TMDB's terms ask for credit wherever its data or images are shown
      meta: [...(f.rating ? [`Rated ${f.rating}`] : []), 'Image: TMDB'],
      image: f.image,
    });
  }
  return out;
}

/** Movie ids: family / animated G-PG films and the allowlisted collections, interleaved. */
async function filmPool(today) {
  const family = [];
  for (const page of [1, 2, 3]) {
    const d = await tmdb('discover/movie', {
      include_adult: 'false', certification_country: 'US', 'certification.lte': 'PG', with_genres: '10751|16',
      'vote_count.gte': '500', sort_by: 'popularity.desc', language: 'en-US', page,
    });
    for (const m of d.results || []) if (!m.adult && m.backdrop_path) family.push(m.id);
  }
  const picked = [];
  for (const id of Object.keys(COLLECTIONS)) {
    const c = await tmdb(`collection/${id}`, { language: 'en-US' }).catch(() => ({}));
    for (const m of c.parts || []) {
      if (!m.adult && m.backdrop_path && m.release_date && m.release_date <= today) picked.push(m.id);
    }
  }
  const pool = [];
  for (let i = 0; i < Math.max(family.length, picked.length); i++) {
    for (const id of [family[i], picked[i]]) if (id && !BLOCKED.has(id) && !pool.includes(id)) pool.push(id);
  }
  return { pool, allowlisted: new Set(picked) };
}

async function readFilm(id) {
  const m = await tmdb(`movie/${id}`, {
    language: 'en-US', append_to_response: 'images,release_dates', include_image_language: 'null',
  });
  // The best-voted backdrop without any text on it, else the default one.
  const best = ((m.images && m.images.backdrops) || []).sort((a, b) => b.vote_average - a.vote_average)[0];
  const us = ((m.release_dates && m.release_dates.results) || []).find((r) => r.iso_3166_1 === 'US');
  const rating = us ? (us.release_dates.map((r) => r.certification).find(Boolean) || '') : '';
  const path = best ? best.file_path : m.backdrop_path;
  return {
    title: m.title,
    year: (m.release_date || '').slice(0, 4),
    overview: m.overview || '',
    rating,
    image: path ? IMG + path : null,
  };
}

async function tmdb(path, params) {
  const key = process.env.TMDB_API_KEY;
  const bearer = key.startsWith('eyJ'); // v4 read access token; else a v3 API key
  const q = new URLSearchParams(params);
  if (!bearer) q.set('api_key', key);
  return json(`https://api.themoviedb.org/3/${path}?${q}`, bearer ? { Authorization: `Bearer ${key}` } : {});
}

// ------------------------------------------------------------------ helpers

async function json(url, headers = {}) {
  const res = await fetch(url, { headers: { ...UA, Accept: 'application/json', ...headers } });
  if (!res.ok) throw new Error(`${new URL(url).host} HTTP ${res.status}`);
  return res.json();
}

/** Whole sentences up to `max` characters ("S.H.I.E.L.D., …" stays whole). */
function shorten(text, max) {
  const sentences = text.split(/(?<=[.!?])\s+/);
  let out = '';
  for (const s of sentences) {
    const next = out ? out + ' ' + s : s;
    if (next.length > max) break;
    out = next;
  }
  if (!out) out = text.slice(0, max).replace(/\s+\S*$/, '') + '…';
  return out.trim();
}

await main();
