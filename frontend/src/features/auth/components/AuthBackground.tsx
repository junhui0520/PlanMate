/*
 * 로그인·가입 화면 배경 (디자인2 A-01~A-05, 9안 '비행 경로 · 지나온 길 점선').
 * - 점으로 된 세계지도 위로 비행기가 출발 핀(뉴욕)에서 도착 핀(서울)까지 점선을 남기며 한 번 날아가고, 마지막 장면에서 멈춘다
 * - 움직임 줄이기를 켠 사용자는 처음부터 마지막 장면(경로 다 그려짐)
 * - 꾸밈 그림이라 화면 읽기 프로그램에는 숨긴다
 * 움직임은 SVG 기본 기능(set·animateMotion)만 쓴다. 좌표는 authBackgroundData.ts
 */
import { useState } from 'react';
import {
  DOT_ROWS,
  FLIGHT_PATH,
  FLIGHT_PATH_LENGTH,
  FLIGHT_SECONDS,
  PLANE_END,
  TRAIL_POINTS,
} from './authBackgroundData';
import './AuthBackground.css';

// 점 지도: 점 하나 = 길이 0인 선 + 둥근 끝(굵기 11) -> 지름 11 원. 원 1,422개를 path 하나로 그린다
const DOT_PATH = DOT_ROWS.split(';')
  .flatMap((row) => {
    const [y, xs] = row.split(':');
    return xs.split(',').map((x) => `M${Number(x) * 20 + 50} ${Number(y) + 24}h0`);
  })
  .join('');

// 물방울 핀 (Figma 897:6889·6890)
const PIN_PATH =
  'M15.25 40.25C6.25 28.25 1.25 22.25 1.25 15.25C1.25 11.537 2.725 7.976 5.35 5.35C7.976 2.725 11.537 1.25 15.25 1.25C18.963 1.25 22.524 2.725 25.15 5.35C27.775 7.976 29.25 11.537 29.25 15.25C29.25 22.25 24.25 28.25 15.25 40.25Z';
// 비행기 (Figma 897:6970, 54 × 54)
const PLANE_ICON =
  'M8.246 21.883L8.891 25.661L25.617 32.53L27.39 42.922C27.518 43.673 27.939 44.343 28.561 44.784C29.184 45.225 29.955 45.401 30.707 45.272C31.459 45.144 32.129 44.723 32.569 44.101C33.01 43.478 33.186 42.707 33.058 41.955L31.285 31.563L44.789 19.538L44.145 15.76L29.835 23.061L28.063 12.67L31.358 9.191L30.875 6.357L24.584 9.374L17.649 8.613L18.132 11.447L22.395 13.636L24.167 24.028L8.246 21.883Z';

function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true;
}

export function AuthBackground() {
  // 화면을 열 때 한 번 정한다 (도중에 설정을 바꿔도 다시 날지 않음)
  const [still] = useState(prefersReducedMotion);

  // 두 겹: 뒤(점 지도)는 로그인 칸 아래, 앞(핀·점선·비행기)은 로그인 칸 위로 지나간다 (디자인 9안).
  // 앞 겹은 누르기를 막지 않는다(pointer-events: none, CSS)
  return (
    <>
      <div className="auth-bg" aria-hidden="true">
        <svg className="auth-bg__svg" viewBox="0 0 1280 820" preserveAspectRatio="xMidYMin slice" focusable="false">
          <path className="auth-bg__dots" d={DOT_PATH} />
        </svg>
      </div>
      <div className="auth-bg auth-bg--front" aria-hidden="true">
        <svg className="auth-bg__svg" viewBox="0 0 1280 820" preserveAspectRatio="xMidYMin slice" focusable="false">
          {/* 출발 핀(보조 강조 파랑)·도착 핀(메인 파랑) */}
          <path d={PIN_PATH} transform="translate(536 14)" fill="#45AEFF" stroke="#fff" strokeWidth="2.5" />
          <path d={PIN_PATH} transform="translate(998 414)" fill="#1B5C8F" stroke="#fff" strokeWidth="2.5" />

          {/* 지나온 점선: 비행기가 지나가면 하나씩 나타난다 */}
          {TRAIL_POINTS.map(([x, y], index) => (
            <circle key={index} className="auth-bg__trail" cx={x} cy={y} r="2" opacity={still ? 1 : 0}>
              {!still && (
                <set
                  attributeName="opacity"
                  to="1"
                  begin={`${(((index * 10) / FLIGHT_PATH_LENGTH) * FLIGHT_SECONDS).toFixed(3)}s`}
                  fill="freeze"
                />
              )}
            </circle>
          ))}

          {/* 비행기: 경로를 따라 날고(머리는 가는 쪽), 도착 핀 위에서 멈춤. 그림은 머리가 아래라 -90도 돌려 오른쪽을 보게 */}
          <g transform={still ? `translate(${PLANE_END.x} ${PLANE_END.y}) rotate(${PLANE_END.angle})` : undefined}>
            {!still && <animateMotion dur={`${FLIGHT_SECONDS}s`} path={FLIGHT_PATH} rotate="auto" fill="freeze" />}
            <path d={PLANE_ICON} transform="rotate(-90) translate(-27 -27)" fill="#1B5C8F" />
          </g>
        </svg>
      </div>
    </>
  );
}
