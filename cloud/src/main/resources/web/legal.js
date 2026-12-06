// 약관·방침 페이지: 사업자 정보를 GET /api/site 에서 받아 [data-biz] 자리에 채우고, 빈 칸은 숨긴다.
// (이 페이지는 로그인 없이 열린다. 페이지 안에 스크립트를 직접 적지 않는 것은 CSP 때문)
async function fillBusiness() {
  let biz;
  try {
    const res = await fetch('/api/site', { cache: 'no-store' });
    if (!res.ok) return;
    biz = (await res.json()).business || {};
  } catch (_) { return; /* 못 받으면 사업자 정보 칸은 숨겨진 채로 */ }
  let any = false;
  for (const dd of document.querySelectorAll('[data-biz]')) {
    const v = String(biz[dd.dataset.biz] || '').trim();
    dd.textContent = v;
    const row = dd.closest('[data-biz-row]');
    if (row) row.hidden = !v;
    if (v) any = true;
  }
  const box = document.querySelector('[data-biz-box]');
  if (box) box.hidden = !any;
}
fillBusiness();
