const http = require('node:http');
const fs = require('node:fs/promises');
const path = require('node:path');

const cities = {
  seoul: [37.5665, 126.9780], incheon: [37.4563, 126.7052],
  suwon: [37.2636, 127.0286], daejeon: [36.3504, 127.3845],
  daegu: [35.8714, 128.6014], gwangju: [35.1595, 126.8526],
  busan: [35.1796, 129.0756], jeju: [33.4996, 126.5312],
};
const cache = new Map();
const pending = new Map();
const newsTopics = {
  politics: { feed: 'politics', query: '국회 OR 정당 OR 청와대' },
  economy: { feed: 'economy', query: '경제 OR 금융 OR 증시' },
  society: { feed: 'society', query: '경찰 OR 교육 OR 노동' },
  world: { feed: 'international', query: '국제 OR 외신 OR 유엔' },
  technology: {
    feed: 'industry', query: '인공지능 OR 반도체 OR 과학',
    matches: /인공지능|\bAI\b|반도체|과학|연구|소프트웨어|로봇|우주|통신|데이터센터|컴퓨터|스마트폰/i,
  },
  sports: { feed: 'sports', query: '야구 OR 축구 OR 농구 OR 배구' },
};

async function download(url) {
  const response = await fetch(url, { signal: AbortSignal.timeout(10000) });
  if (!response.ok) throw new Error('Upstream HTTP ' + response.status);
  return response;
}

async function weather([latitude, longitude]) {
  const query = new URLSearchParams({
    latitude, longitude, timezone: 'Asia/Seoul', forecast_days: '5',
    current: 'temperature_2m,apparent_temperature,weather_code',
    hourly: 'temperature_2m,precipitation_probability',
    daily: 'weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max',
  });
  const response = await download('https://api.open-meteo.com/v1/forecast?' + query);
  const { current, daily, hourly } = await response.json();
  if (!current || !daily || !Array.isArray(daily.time)) throw new Error('Missing forecast');
  return { current, daily, hourly };
}

function rssText(item, name) {
  const field = new RegExp('<' + name + '(?:\\s[^>]*)?>([\\s\\S]*?)</' + name + '>');
  const value = (item.match(field)?.[1] || '').trim();
  if (value.startsWith('<![CDATA[') && value.endsWith(']]>')) return value.slice(9, -3);
  const entities = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };
  return value.replace(/&(amp|lt|gt|quot|apos|#\d+|#x[0-9a-f]+);/gi, (entity, key) => {
    if (key[0] !== '#') return entities[key] ?? entity;
    const code = key[1].toLowerCase() === 'x' ? parseInt(key.slice(2), 16) : Number(key.slice(1));
    return code <= 0x10ffff ? String.fromCodePoint(code) : entity;
  });
}

async function readFeed(url, origin, publisher = '', matches) {
  const response = await download(url);
  const xml = await response.text();
  const stories = [];
  for (const [item] of xml.matchAll(/<item\b[^>]*>[\s\S]*?<\/item>/g)) {
    let title = rssText(item, 'title');
    const source = publisher || rssText(item, 'source');
    const url = URL.parse(rssText(item, 'link'));
    if (!title || url?.origin !== origin) continue;
    if (source && title.endsWith(' - ' + source)) title = title.slice(0, -source.length - 3);
    if (matches && !matches.test(title)) continue;
    stories.push({ title, source, url: url.href, published: rssText(item, 'pubDate') });
    if (stories.length === 8) break;
  }
  if (!stories.length) throw new Error('Empty news feed');
  return stories;
}

async function news(topic) {
  const settings = topic ? newsTopics[topic] : null;
  if (settings?.feed) {
    try {
      return await readFeed('https://www.yna.co.kr/rss/' + settings.feed + '.xml',
        'https://www.yna.co.kr', '연합뉴스', settings.matches);
    } catch (error) {
      console.error('Yonhap feed:', settings.feed, error.message);
    }
  }
  const query = new URLSearchParams({ hl: 'ko', gl: 'KR', ceid: 'KR:ko' });
  if (settings) query.set('q', settings.query + ' when:3d');
  return readFeed('https://news.google.com/' + (settings ? 'rss/search' : 'rss') + '?' + query,
    'https://news.google.com');
}

async function recent(key, load) {
  const saved = cache.get(key);
  if (saved && Date.now() / 1000 - saved.updated < 600) return saved;
  if (!pending.has(key)) {
    pending.set(key, (async () => {
      try {
        const result = { data: await load(), updated: Date.now() / 1000 };
        cache.delete(key);
        cache.set(key, result);
        if (cache.size > 128) cache.delete(cache.keys().next().value);
        return result;
      } catch (error) {
        console.error(key, error.cause?.message || error.message);
        if (saved) return { ...saved, stale: true };
        throw error;
      } finally {
        pending.delete(key);
      }
    })());
  }
  return pending.get(key);
}

function reply(response, status, type, data) {
  response.writeHead(status, { 'Content-Type': type + '; charset=utf-8', 'Cache-Control': 'no-store' });
  response.end(type === 'application/json' ? JSON.stringify(data) : data);
}

const port = Number(process.env.BRIEFING_PORT || 8080);
http.createServer(async (request, response) => {
  try {
    const url = new URL(request.url, 'http://localhost');
    if (url.pathname === '/' || url.pathname === '/index.html') {
      reply(response, 200, 'text/html', await fs.readFile(path.join(__dirname, 'index.html')));
    } else if (url.pathname === '/api/weather') {
      const city = url.searchParams.get('city') || 'seoul';
      if (!Object.hasOwn(cities, city)) return reply(response, 400, 'application/json', { error: 'Unknown city' });
      let coordinates = cities[city];
      if (url.searchParams.has('lat') || url.searchParams.has('lon')) {
        const latitude = Number(url.searchParams.get('lat') ?? NaN);
        const longitude = Number(url.searchParams.get('lon') ?? NaN);
        if (!Number.isFinite(latitude) || !Number.isFinite(longitude) || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) {
          return reply(response, 400, 'application/json', { error: 'Invalid coordinates' });
        }
        coordinates = [latitude.toFixed(2), longitude.toFixed(2)];
      }
      reply(response, 200, 'application/json', await recent('weather:' + coordinates.join(','), () => weather(coordinates)));
    } else if (url.pathname === '/api/news') {
      const topic = url.searchParams.get('topic');
      if (topic !== null && !Object.hasOwn(newsTopics, topic)) {
        return reply(response, 400, 'application/json', { error: 'Unknown news topic' });
      }
      reply(response, 200, 'application/json', await recent('news:' + (topic || 'top'), () => news(topic)));
    } else {
      reply(response, 404, 'application/json', { error: 'Not found' });
    }
  } catch {
    reply(response, 502, 'application/json', { error: 'Feed unavailable' });
  }
}).listen(port, '0.0.0.0', () => console.log('Dashboard: http://localhost:' + port));
