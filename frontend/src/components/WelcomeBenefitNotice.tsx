import { AI_FEATURES } from '../constants/aiFeatures';
import type { AiDailyUsage } from '../types/aiUsage';

interface WelcomeBenefitNoticeProps {
  usage: AiDailyUsage | null;
}

// 신규 가입자 혜택 안내 — 서버가 혜택 적용 중(active)이라고 알려준 경우에만 렌더링한다.
// 적용 중이 아니면 null을 반환해 요소 자체가 없으므로 빈 여백도 남지 않는다.
// 남은 일수와 횟수는 모두 서버 값이며 프론트에서 계산하거나 고정해 두지 않는다.
export default function WelcomeBenefitNotice({ usage }: WelcomeBenefitNoticeProps) {
  if (!usage?.welcomeBenefit?.active) return null;

  return (
    <section className="welcome-benefit" aria-label="신규 가입자 혜택 안내">
      <div className="welcome-benefit-header">
        <svg
          className="welcome-benefit-icon"
          width="16"
          height="16"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          <polyline points="20 12 20 21 4 21 4 12" />
          <rect x="2" y="7" width="20" height="5" />
          <line x1="12" y1="21" x2="12" y2="7" />
          <path d="M12 7H7.5a2.5 2.5 0 0 1 0-5C11 2 12 7 12 7z" />
          <path d="M12 7h4.5a2.5 2.5 0 0 0 0-5C13 2 12 7 12 7z" />
        </svg>
        <h4 className="welcome-benefit-title">신규 가입자 혜택 적용 중</h4>
        <span className="welcome-benefit-days">
          남은 기간 <strong>{usage.welcomeBenefit.remainingDays}일</strong>
        </span>
      </div>
      <p className="welcome-benefit-desc">혜택 기간 동안 AI 도구 하루 이용권 개수가 늘어납니다.</p>
      <ul className="welcome-benefit-list">
        {AI_FEATURES.map(({ key, label }) => (
          <li key={key}>
            <span>{label}</span>
            <span className="welcome-benefit-count">
              <strong>하루 {usage[key].limit}회</strong>
              {usage[key].basicLimit !== undefined && <span>기본 {usage[key].basicLimit}회</span>}
            </span>
          </li>
        ))}
      </ul>
      <p className="welcome-benefit-desc">혜택 기간이 끝나면 기본 이용권으로 전환됩니다.</p>
    </section>
  );
}
