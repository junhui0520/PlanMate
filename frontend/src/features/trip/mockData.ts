/*
 * 가짜 데이터는 12/03에 껐다(실제 서버로 연결). B 화면은 더 이상 이 파일을 쓰지 않는다.
 * C의 AiRecommend.tsx가 아직 MOCK_SYNC_PREVIEW를 봐서 이 값만 남겨 둔다.
 * TODO(B): C가 AI·경로 쪽 가짜 데이터(aiMock.ts, USE_MOCK)를 정리하면 이 파일과 tripApi.ts의 USE_MOCK을 지운다.
 */

// 실시간 연결 미리 보기 (예전 가짜 데이터용). USE_MOCK이 false라서 지금은 의미 없음
export const MOCK_SYNC_PREVIEW = false;
