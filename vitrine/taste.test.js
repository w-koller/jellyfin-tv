/* Checks the Reels scoring in vitrine.js with made-up users. Run: node vitrine/taste.test.js */
const fs = require('fs'), path = require('path'), assert = require('assert');
const src = fs.readFileSync(path.join(__dirname, 'vitrine.js'), 'utf8');
const M = new Function(src.slice(src.indexOf('/* taste:start'), src.indexOf('/* taste:end */')) + '; return TasteMath;')();
const NOW = Date.UTC(2026, 11, 26), HALF = 60;
let seed = 7;
const rand = () => ((seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648);

const GENRES = ['Horror', 'Comedy', 'Drama', 'Action', 'Animation'];
const lib = [];
for (let i = 0; i < 170; i++) {
  lib.push(M.compact({
    Id: 'i' + i, Name: 'Title ' + i, Type: i % 3 ? 'Movie' : 'Series', LocalTrailerCount: 1,
    Genres: [GENRES[i % 5], GENRES[Math.floor(i / 5) % 5]].filter((g, n, a) => a.indexOf(g) === n), People: [{ Type: 'Actor', Name: 'A' + (i % 40) }, { Type: 'Director', Name: 'D' + (i % 30) }],
    ProductionYear: 1980 + (i % 45), CommunityRating: 5 + (i % 5), UserData: {}
  }));
}
const rare = M.rarity(lib);
const has = (e, g) => e.f.some((x) => x[0] === 'g:' + g);
function feed(w, n, seen = {}) {
  const out = [];
  while (out.length < n) {
    const left = lib.filter((e) => !out.some((o) => o.e === e));
    out.push(M.pick(left, { w, seen, rare, now: NOW, wildcard: 0.25, rand, recent: out.slice(-2).map((o) => o.e.genre) }));
  }
  return out;
}
const share = (w, g, n = 20, runs = 200) => {
  let c = 0;
  for (let r = 0; r < runs; r++) c += feed(w, n).filter((o) => has(o.e, g)).length;
  return c / (n * runs);
};
const learn = (w, g, v, n) => { lib.filter((e) => e.genre === g).slice(0, n).forEach((e) => M.add(w, M.deltas(e, v))); return w; };

const base = share({}, 'Horror');
const fan = learn(learn({}, 'Horror', 1.5, 6), 'Comedy', -0.4, 8);
const fanHorror = share(fan, 'Horror'), fanComedy = share(fan, 'Comedy'), baseComedy = share({}, 'Comedy');
console.log('horror share: no history %s, horror fan %s; comedy: %s -> %s', base.toFixed(2), fanHorror.toFixed(2), baseComedy.toFixed(2), fanComedy.toFixed(2));
assert(fanHorror > base * 1.3, 'a horror fan sees more horror');
assert(fanComedy < baseComedy, 'and less of what they skip');
assert(fanComedy > 0.05, 'but skipped genres never vanish');

const wild = feed(fan, 160).filter((o) => o.wild).length / 160;
console.log('wildcards: %s', wild.toFixed(2));
assert(wild > 0.15 && wild < 0.35, 'about one in four is a wildcard');
assert(!feed({}, 50).some((o) => o.wild), 'no history: plain shuffle');

for (let r = 0; r < 200; r++) {
  const g = feed(fan, 30).map((o) => o.e.genre);
  g.forEach((x, i) => assert(!(i > 1 && x === g[i - 1] && x === g[i - 2]), 'no main genre three times running'));
}

const old = { v: 1, t: NOW, w: { ...fan }, seen: { i1: NOW } };
const later = M.aged(old, NOW + HALF * M.DAY, HALF);
assert(Math.abs(later.w['g:Horror'] - fan['g:Horror'] / 2) < 1e-9, 'weights halve in 60 days');
assert(!later.seen.i1, 'recently shown titles are forgotten after a few days');
const year = M.aged(old, NOW + 240 * M.DAY, HALF).w;
learn(year, 'Animation', 1.5, 6);
assert(share(year, 'Animation') > share(year, 'Horror'), 'new taste overtakes the old one');

const watched = lib.map((e, i) => ({ ...e, liked: e.genre === 'Horror' ? 0.6 : 0, lastPlayed: NOW - i * M.DAY }));
const prior = M.prior(watched, NOW);
assert(share(prior, 'Horror') > base * 1.2, 'watch history works from day one');
assert(Math.max(...Object.values(prior)) <= 2.5 + 1e-9, 'history stays on a scale signals can outweigh');
assert.strictEqual(M.reason(lib[0], fan, rare), 'Horror');

const seen = {}; lib.slice(0, 85).forEach((e) => { seen[e.Id] = NOW; });
const again = feed(fan, 40, seen).filter((o) => seen[o.e.Id]).length / 40;
console.log('just-seen titles in next feed: %s (half the library was seen)', again.toFixed(2));
assert(again < 0.2, 'titles just seen wait their turn');

const big = { v: 1, t: NOW, w: {}, seen: {} };
for (let i = 0; i < 900; i++) { big.w['p:Some Person Name ' + i] = (i - 450) / 100; big.seen['0123456789abcdef0123456789abc' + i] = NOW - i; }
const size = JSON.stringify(M.trim(big)).length;
console.log('largest saved profile: %d bytes', size);
assert(size < 14000);
console.log('All checks passed');
