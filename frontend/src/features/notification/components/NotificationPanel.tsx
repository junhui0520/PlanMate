import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { getNotifications, readAllNotifications, readNotification } from '../api/notificationApi';
import type { NotificationResponse } from '../api/notificationApi';
import { NotificationItem } from './NotificationItem';
import './NotificationPanel.css';

// SUP-03-01 안내 문구
const MSG_EMPTY = '받은 알림이 없어요.';
const MSG_LOAD_FAILED = '알림을 불러오지 못했어요.';
const LABEL_RETRY = '다시 시도';
// 서버 문구가 없을 때(네트워크 실패) 공통 문구 (contracts/common.yaml INTERNAL_SERVER_ERROR와 같은 글자)
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

export interface NotificationPanelProps {
  /** 패널 위쪽 끝(px, 화면 기준). GNB 바로 아래 */
  top: number;
  onClose: () => void;
  /** 모두 읽음 응답의 안 읽은 수로 배지를 맞춘다 */
  onUnreadCount: (count: number) => void;
  /** 알림 하나를 읽은 뒤 배지를 다시 조회한다 */
  onRefreshCount: () => void;
}

// 다음 page를 붙일 때 그사이 새 알림으로 밀려 겹친 줄은 뺀다
function appendUnique(prev: NotificationResponse[], next: NotificationResponse[]): NotificationResponse[] {
  const ids = new Set(prev.map((item) => item.notificationId));
  return [...prev, ...next.filter((item) => !ids.has(item.notificationId))];
}

function errorMessage(error: unknown): string {
  return error instanceof ApiError && error.message ? error.message : MSG_REQUEST_FAILED;
}

/**
 * 알림함 (SUP-03-01, Figma A-16). GNB 아래 오른쪽에 붙는 420px 세로 패널, 나머지 화면은 어둡게 덮는다.
 * - 열 때마다 0페이지부터 새로 불러오고, 목록 끝까지 내리면 다음 20개 (hasNext일 때)
 * - 불러오기 실패는 상태 창 "알림을 불러오지 못했어요." [다시 시도] (닫을 때까지 남음, 패널 안은 비워 둠)
 * - 닫기: 종 다시 누르기·어두운 바깥 누르기·Esc·알림을 눌러 이동할 때·화면 주소가 바뀔 때(NotificationBell).
 *   알림함은 입력 칸이 없어 닫아도 잃는 내용이 없으므로 공통 Modal(바깥·Esc로 닫지 않음)과 달리 바깥·Esc로 닫는다.
 */
export function NotificationPanel({ top, onClose, onUnreadCount, onRefreshCount }: NotificationPanelProps) {
  const titleId = useId();
  const toast = useToast();
  const navigate = useNavigate();
  const panelRef = useRef<HTMLElement>(null);
  const bodyRef = useRef<HTMLDivElement>(null);
  const sentinelRef = useRef<HTMLDivElement>(null);

  const [items, setItems] = useState<NotificationResponse[]>([]);
  const [loadedPage, setLoadedPage] = useState(-1); // 마지막으로 받은 page (아직 없으면 -1)
  const [hasNext, setHasNext] = useState(false);
  const [loadingPage, setLoadingPage] = useState<number | null>(0); // 지금 불러오는 page (열자마자 0페이지)
  const [failedPage, setFailedPage] = useState<number | null>(null); // 실패한 page ([다시 시도] 전까지 자동으로 다시 부르지 않음)
  const [readingAll, setReadingAll] = useState(false);
  const [readingId, setReadingId] = useState<number | null>(null);

  const mountedRef = useRef(false);
  const requestSeqRef = useRef(0); // 늦게 온 옛 목록 응답은 버린다
  const loadRef = useRef<(page: number) => void>(() => {}); // [다시 시도]가 부를 최신 load

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      requestSeqRef.current += 1;
    };
  }, []);

  // 서버에서 page를 받아 목록에 넣는다 (불러오는 중 표시는 부르는 쪽이 먼저 켠다)
  const fetchPage = useCallback(
    (page: number) => {
      requestSeqRef.current += 1;
      const seq = requestSeqRef.current;
      getNotifications(page)
        .then((res) => {
          if (seq !== requestSeqRef.current) return;
          setItems((prev) => (page === 0 ? res.content : appendUnique(prev, res.content)));
          setLoadedPage(page);
          setHasNext(res.hasNext);
          setLoadingPage(null);
        })
        .catch(() => {
          if (seq !== requestSeqRef.current) return;
          setLoadingPage(null);
          setFailedPage(page);
          toast.show({
            message: MSG_LOAD_FAILED,
            type: 'error',
            // [다시 시도]는 실패한 그 page를 다시 부른다 (패널을 닫았으면 아무것도 하지 않음)
            action: {
              label: LABEL_RETRY,
              onClick: () => {
                if (mountedRef.current) loadRef.current(page);
              },
            },
          });
        });
    },
    [toast],
  );

  // 다음 page·[다시 시도]: 불러오는 중으로 바꾸고 받는다
  const load = useCallback(
    (page: number) => {
      setFailedPage(null);
      setLoadingPage(page);
      fetchPage(page);
    },
    [fetchPage],
  );

  useEffect(() => {
    loadRef.current = load;
  }, [load]);

  // 열 때마다 0페이지부터 새로 (처음 상태가 이미 '0페이지 불러오는 중')
  useEffect(() => {
    fetchPage(0);
  }, [fetchPage]);

  // 열린 동안 뒤 화면 스크롤 잠금(패널 위치가 GNB 아래에 고정되게), 패널로 포커스 이동
  useEffect(() => {
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    panelRef.current?.focus();
    return () => {
      document.body.style.overflow = previousOverflow;
    };
  }, []);

  // Esc로 닫기
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose();
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [onClose]);

  // 목록 끝까지 내리면 다음 20개
  const canLoadMore = hasNext && loadingPage === null && failedPage === null && loadedPage >= 0;
  useEffect(() => {
    const sentinel = sentinelRef.current;
    const root = bodyRef.current;
    if (!canLoadMore || !sentinel || !root) return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) load(loadedPage + 1);
      },
      { root },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [canLoadMore, loadedPage, load]);

  // [모두 읽음]: 목록 줄을 모두 읽음으로, 배지는 응답 값으로
  const handleReadAll = () => {
    setReadingAll(true);
    readAllNotifications()
      .then((res) => {
        if (!mountedRef.current) return;
        setItems((prev) => prev.map((item) => ({ ...item, read: true })));
        onUnreadCount(res.unreadCount);
      })
      .catch((error: unknown) => {
        if (mountedRef.current) toast.show({ message: errorMessage(error), type: 'error' });
      })
      .finally(() => {
        if (mountedRef.current) setReadingAll(false);
      });
  };

  // 알림 누름: 읽음 → 그 줄을 읽음으로 → 이동(알림함 닫음) 또는 안내
  const handleSelect = (item: NotificationResponse) => {
    if (readingId !== null) return;
    setReadingId(item.notificationId);
    readNotification(item.notificationId)
      .then((res) => {
        if (!item.read) onRefreshCount();
        // 응답 전에 알림함을 닫았으면 이동·안내하지 않는다
        if (!mountedRef.current) return;
        if (!item.read) {
          setItems((prev) =>
            prev.map((row) => (row.notificationId === item.notificationId ? { ...row, read: true } : row)),
          );
        }
        if (res.moveTo === 'TRIP' && res.moveId !== null) {
          onClose();
          navigate(`/trips/${res.moveId}`);
        } else if (res.moveTo === 'POST' && res.moveId !== null) {
          onClose();
          navigate(`/community/${res.moveId}`);
        } else if (res.moveTo === 'INQUIRY' && res.moveId !== null) {
          // ADM-06-02 문의 답변 → 내 문의 상세
          onClose();
          navigate(`/cs/inquiries/${res.moveId}`);
        } else if (res.moveTo === 'COMMUNITY') {
          // ADM-01-02·03 이용 제한·해제 → 커뮤니티 목록 (제한 중이면 맨 위 안내 띠에 사유·기간)
          onClose();
          navigate('/community');
        } else if (item.type === 'POST_ADMIN_HIDDEN') {
          // ADM-02-03 관리자 비공개 → 마이페이지 내 게시글(PUB-02-04, '관리자 비공개' 상태를 봄). 서버는 이동할 곳을 주지 않아 화면에서 정함 (12/07 D 요청)
          onClose();
          navigate('/mypage/posts');
        } else if (res.notice) {
          toast.show({ message: res.notice, type: 'error' });
        }
      })
      .catch((error: unknown) => {
        // 401은 client.ts가 로그인 화면으로 보낸다
        if (error instanceof ApiError && error.status === 401) return;
        if (mountedRef.current) toast.show({ message: errorMessage(error), type: 'error' });
      })
      .finally(() => {
        if (mountedRef.current) setReadingId(null);
      });
  };

  const firstLoading = loadedPage < 0 && loadingPage === 0;
  const firstFailed = loadedPage < 0 && failedPage === 0;

  return createPortal(
    <>
      <div className="pm-notification-backdrop" style={{ top }} onClick={onClose} aria-hidden="true" />
      <section
        ref={panelRef}
        className="pm-notification-panel"
        style={{ top }}
        role="dialog"
        aria-labelledby={titleId}
        tabIndex={-1}
      >
        <div className="pm-notification-panel__header">
          <h2 id={titleId} className="pm-notification-panel__title">
            알림
          </h2>
          <Button
            variant="text"
            className="pm-notification-panel__read-all"
            onClick={handleReadAll}
            loading={readingAll}
          >
            모두 읽음
          </Button>
        </div>
        <div ref={bodyRef} className="pm-notification-panel__body">
          {firstLoading && <Loading variant="line" count={5} />}
          {!firstLoading && !firstFailed && loadedPage >= 0 && items.length === 0 && <EmptyState message={MSG_EMPTY} />}
          {items.length > 0 && (
            <ul className="pm-notification-panel__list">
              {items.map((item) => (
                <NotificationItem key={item.notificationId} item={item} onSelect={handleSelect} />
              ))}
            </ul>
          )}
          {loadingPage !== null && loadingPage > 0 && <Loading variant="line" count={2} />}
          {hasNext && <div ref={sentinelRef} className="pm-notification-panel__sentinel" />}
        </div>
      </section>
    </>,
    document.body,
  );
}
