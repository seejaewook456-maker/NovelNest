import { Outlet } from 'react-router-dom';

// 사이드바가 없는 일반 페이지(작품 목록/작품 생성)용 콘텐츠 영역 — 기존 MainLayout의 <main>을 그대로 옮긴 것이다.
export default function ContentLayout() {
  return (
    <main className="main-content">
      <Outlet />
    </main>
  );
}
