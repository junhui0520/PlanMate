#!/usr/bin/env node
/*
 * GeoNames 도시 목록 -> PlanMate 도시 파일 만들기 (TRP-01-02, 12/01 GeoNames로 결정)
 *
 * 처음 한 번만 실행한다. 결과 파일(cities.tsv)을 저장소에 넣으면 서버가 켜질 때 CITY가 비어 있으면 자동으로 채운다.
 * 데이터: GeoNames (https://www.geonames.org), CC BY 4.0 -> 화면에 "도시 정보: GeoNames" 표시
 *
 * 준비 (같은 폴더에 압축을 푼 원본 3개)
 *   - cities15000.txt      (cities15000.zip, 인구 1.5만 이상 도시)
 *   - countryInfo.txt      (국가 정보)
 *   - alternateNamesV2.txt (alternateNamesV2.zip, 언어별 이름. 아주 큼, 한 줄씩 읽음)
 * 실행
 *   node build-cities.mjs <원본 폴더> <결과 파일>
 *   예) node build-cities.mjs C:\Users\User\Downloads\geonames backend\src\main\resources\geonames\cities.tsv
 *
 * 결과 한 줄(탭으로 구분)
 *   GeoNames ID, 보여 줄 이름(NAME_KO), 영어 이름(NAME_EN), 국가 코드, 국가 이름(한국어), 시간대(IANA),
 *   위도, 경도, 인구, 검색용 이름들("|"로 구분: 한국어 이름 전부 + 영어 이름)
 *
 * 보여 줄 이름 규칙 (12/01 B 결정)
 *   한국어 이름 중 짧은 이름(isShortName) -> 대표 이름(isPreferredName) -> 가장 짧은 이름. 한국어가 없으면 영어 이름
 *   예) 서울특별시·서울 -> 서울
 * 흔히 부르는 이름(isColloquial, 예: 나트랑)은 검색에만 쓰고 보여 줄 이름으로는 고르지 않는다
 * 넣지 않는 것: 옛 이름(isHistoric), 도시 안의 구역·사라진 곳(PPLX·PPLH·PPLQ·PPLW), 시간대 없는 곳
 * 국내 보충 이름(같은 폴더 kr-names.tsv, 12/01 A 요청): 한국어 이름이 없거나 한자로 골라진 국내 도시는
 *   그 파일의 이름을 보여 줄 이름으로 쓰고, 이름·별칭을 검색용 이름 맨 앞에 더한다
 */
import { createReadStream, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';

const [srcDir, outFile] = process.argv.slice(2);
if (!srcDir || !outFile) {
  console.error('사용법: node build-cities.mjs <원본 폴더> <결과 파일>');
  process.exit(1);
}
for (const name of ['cities15000.txt', 'countryInfo.txt', 'alternateNamesV2.txt']) {
  if (!existsSync(join(srcDir, name))) {
    console.error(`원본 파일이 없어요: ${join(srcDir, name)} (zip은 압축을 풀어 주세요)`);
    process.exit(1);
  }
}

const SKIP_FEATURE_CODES = new Set(['PPLX', 'PPLH', 'PPLQ', 'PPLW']);
const clean = (text) => text.replace(/[\t\r\n|]/g, ' ').trim();
// DB 칸 길이: 이름·국가 이름 100자, 검색용 이름 200자 (넘으면 자름 / 별칭은 뺌)
const cut = (text, max) => [...text].slice(0, max).join('');

async function eachLine(file, onLine) {
  const lines = createInterface({ input: createReadStream(join(srcDir, file), 'utf8'), crlfDelay: Infinity });
  for await (const line of lines) {
    if (line && !line.startsWith('#')) onLine(line.split('\t'));
  }
}

// 0) 국내 보충 이름: GeoNames ID -> { name, aliases }
const krNames = new Map();
for (const line of readFileSync(join(dirname(fileURLToPath(import.meta.url)), 'kr-names.tsv'), 'utf8').split(/\r?\n/)) {
  if (!line.trim() || line.startsWith('#')) continue;
  const [id, name, aliases = ''] = line.split('\t');
  krNames.set(id, { name: clean(name), aliases: aliases.split('|').map(clean).filter(Boolean) });
}
console.log(`국내 보충 이름 ${krNames.size}곳`);

// 1) 국가: 국가 코드·영어 이름·국가 GeoNames ID
const countries = new Map(); // 국가 코드 -> { nameEn, geonameId }
const countryByGeonameId = new Map(); // 국가 GeoNames ID -> 국가 코드
await eachLine('countryInfo.txt', (c) => {
  countries.set(c[0], { nameEn: clean(c[4]), geonameId: c[16] });
  countryByGeonameId.set(c[16], c[0]);
});
console.log(`국가 ${countries.size}곳`);

// 2) 도시
const cities = new Map(); // GeoNames ID -> 도시
await eachLine('cities15000.txt', (c) => {
  const [id, name, ascii, , lat, lng, , featureCode, countryCode] = c;
  const timezone = c[17];
  if (SKIP_FEATURE_CODES.has(featureCode) || !timezone || !countries.has(countryCode)) return;
  cities.set(id, {
    id, name: clean(name), ascii: clean(ascii), lat, lng, countryCode, timezone,
    population: Number(c[14]) || 0, ko: [], en: [],
  });
});
console.log(`도시 ${cities.size}곳`);

// 3) 언어별 이름 (한국어·영어만)
const countryKo = new Map(); // 국가 코드 -> 한국어 이름 후보들
let read = 0;
await eachLine('alternateNamesV2.txt', (c) => {
  if (++read % 2_000_000 === 0) console.log(`  이름 ${read.toLocaleString()}줄 읽는 중...`);
  const [, geonameId, lang, rawName, preferred, short, colloquial, historic] = c;
  if ((lang !== 'ko' && lang !== 'en') || historic === '1') return;
  const name = clean(rawName);
  if (!name) return;
  const entry = { name, preferred: preferred === '1', short: short === '1', colloquial: colloquial === '1' };
  const city = cities.get(geonameId);
  if (city) {
    (lang === 'ko' ? city.ko : city.en).push(entry);
    return;
  }
  const countryCode = countryByGeonameId.get(geonameId);
  if (countryCode && lang === 'ko') {
    const list = countryKo.get(countryCode) ?? [];
    list.push(entry);
    countryKo.set(countryCode, list);
  }
});

// 짧은 이름 -> 대표 이름 -> 가장 짧은 이름
function pick(all) {
  const list = all.filter((n) => !n.colloquial);
  if (list.length === 0) return null;
  return (
    list.find((n) => n.short) ??
    list.find((n) => n.preferred) ??
    [...list].sort((a, b) => [...a.name].length - [...b.name].length || a.name.localeCompare(b.name))[0]
  ).name;
}

// 4) 결과 파일 (인구 많은 순)
const rows = [...cities.values()]
  .sort((a, b) => b.population - a.population || Number(a.id) - Number(b.id))
  .map((city) => {
    const nameEn = city.en.find((n) => n.preferred)?.name ?? city.name;
    const kr = krNames.get(city.id);
    const nameKo = kr?.name ?? pick(city.ko) ?? nameEn;
    const country = countries.get(city.countryCode);
    const countryName = pick(countryKo.get(city.countryCode) ?? []) ?? country.nameEn;
    const names = [...(kr ? [kr.name, ...kr.aliases] : []), ...city.ko.map((n) => n.name), nameEn, city.name, city.ascii];
    const aliases = [...new Set(names.filter(Boolean))].filter((n) => [...n].length <= 200);
    return [city.id, cut(nameKo, 100), cut(nameEn, 100), city.countryCode, cut(countryName, 100), city.timezone,
      city.lat, city.lng, city.population, aliases.join('|')].join('\t');
  });

mkdirSync(dirname(outFile), { recursive: true });
writeFileSync(outFile, rows.join('\n') + '\n', 'utf8');
const withKo = [...cities.values()].filter((c) => c.ko.length > 0).length;
console.log(`완료: ${outFile} (도시 ${rows.length}곳, 한국어 이름 있는 도시 ${withKo}곳)`);
