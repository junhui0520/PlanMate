/*
 * 외부 지도 길찾기 열기 (RTE-05-01). 나의 출발 안내 창의 [길찾기] (12/03 와이어프레임, 버튼 하나).
 *
 * 기능정의서 v34 그대로
 * - 방향: 출발 장소 -> 출발 공항. 지도 서비스는 카카오맵(출발 장소·공항 모두 국내)
 * - 카카오맵에 보이는 출발 이름은 주소가 아니라 "집" (개인정보 보호, 서버 PersonalTransferService.ORIGIN_NAME)
 * - 누르면 안내 창: "선택한 지도 서비스에 출발·도착 위치가 전달돼요." [열기] [취소]
 * - PC: 새 탭으로 열림 (1차는 PC 화면만이라 앱 열기는 없음)
 * - 장소 미설정: "출발 장소와 공항을 먼저 설정해 주세요." [설정]
 * - 연결 실패: "지도 서비스를 열지 못했어요. 잠시 후 다시 시도해 주세요."
 * - 링크는 그때그때 화면에서 만들고 서버·로그에 저장하지 않는다. 여행 참여자에게 공유하지 않는다
 *
 * 새 탭은 [열기]를 누른 순간 먼저 연다(좌표를 받은 뒤에 열면 브라우저가 팝업으로 막음). 좌표를 받으면 그 탭을 카카오맵으로 보낸다.
 */
import { useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import type { ButtonProps } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { useToast } from '../../../shared/hooks/useToast';
import { PERSONAL_TRANSFER_TEXT, getRoutePoints, kakaoDirectionsUrl } from '../api/routeApi';
import type { AirportCode } from '../api/routeApi';

export interface ExternalRouteButtonProps {
  tripId: number;
  /** 출발 장소 기본 주소. 없으면 '장소 미설정' */
  originAddress: string | null;
  /** 출발 공항. 없으면 '장소 미설정' */
  airportCode: AirportCode | null;
  /** 버튼 글자 (나의 출발 안내 창: 길찾기) */
  label: string;
  variant?: ButtonProps['variant'];
  /** '장소 미설정' 안내의 [설정]을 눌렀을 때. 없으면 [설정] 없이 문구만 */
  onNeedSetup?: () => void;
}

export function ExternalRouteButton({
  tripId,
  originAddress,
  airportCode,
  label,
  variant = 'secondary',
  onNeedSetup,
}: ExternalRouteButtonProps) {
  const toast = useToast();
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [opening, setOpening] = useState(false);

  const address = originAddress?.trim() ?? '';

  const start = () => {
    if (!address || !airportCode) {
      toast.show({
        message: PERSONAL_TRANSFER_TEXT.notSet,
        type: 'error',
        action: onNeedSetup ? { label: '설정', onClick: onNeedSetup } : undefined,
      });
      return;
    }
    setConfirmOpen(true);
  };

  const open = async () => {
    if (!airportCode) return;
    // 누른 순간 빈 탭을 연다. 막히면(팝업 차단) 연결 실패
    const tab = window.open('', '_blank');
    if (!tab) {
      toast.show({ message: PERSONAL_TRANSFER_TEXT.openFailed, type: 'error' });
      return;
    }
    tab.opener = null; // 새 탭이 이 화면을 건드리지 못하게
    setOpening(true);
    try {
      const points = await getRoutePoints(tripId, address, airportCode);
      tab.location.replace(kakaoDirectionsUrl(points));
      setConfirmOpen(false);
    } catch (error) {
      tab.close();
      if (error instanceof ApiError && error.status === 401) return; // 로그인 화면 이동은 공통 처리
      toast.show({ message: PERSONAL_TRANSFER_TEXT.openFailed, type: 'error' });
    } finally {
      setOpening(false);
    }
  };

  return (
    <>
      <Button variant={variant} onClick={start}>
        {label}
      </Button>
      <ConfirmDialog
        open={confirmOpen}
        message={PERSONAL_TRANSFER_TEXT.confirm}
        confirmLabel="열기"
        confirmLoading={opening}
        onConfirm={() => void open()}
        onCancel={() => setConfirmOpen(false)}
      />
    </>
  );
}
