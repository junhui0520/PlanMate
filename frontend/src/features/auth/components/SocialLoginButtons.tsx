import { Button } from '../../../shared/components/Button';

/**
 * 소셜 로그인 버튼 4개 (Figma A-01). 지금은 모두 비활성(결정 9).
 * TODO(ACC-03-01): 카카오·네이버·구글·Apple 인증 연결
 */
export function SocialLoginButtons() {
  return (
    <div className="pm-auth__social">
      <Button variant="secondary" className="pm-auth__wide" disabled>
        카카오로 시작하기
      </Button>
      <Button variant="secondary" className="pm-auth__wide" disabled>
        네이버로 시작하기
      </Button>
      <Button variant="secondary" className="pm-auth__wide" disabled>
        구글로 시작하기
      </Button>
      <Button variant="secondary" className="pm-auth__wide" disabled>
        Apple로 시작하기
      </Button>
    </div>
  );
}
