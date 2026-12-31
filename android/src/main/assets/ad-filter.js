// Hide advertising slots even when the site inserts them after initial load.
(() => {
  if (window.top !== window || document.getElementById('ninive-ad-filter')) return;
  const install = () => {
    if (!document.documentElement || document.getElementById('ninive-ad-filter')) return;
    const style = document.createElement('style');
    style.id = 'ninive-ad-filter';
    style.textContent = `
      ins.adsbygoogle, [data-ad-slot], [data-ad-client], [data-ad-unit],
      [id^="div-gpt-ad"], [id^="google_ads_"], [id^="aswift_"],
      .ad-container, .ad-wrapper, .ad-banner, .adsbox, .adsbygoogle, .ad-overlay,
      .ad-placement, .ad-unit, .advertisement, .sticky-ad, .popup-ad, .popunder,
      iframe[src*="doubleclick.net"], iframe[src*="magsrv.com"],
      a[href*="zq7.online"], a[href*="zq7.games"], a[href*="h47cd4.com"],
      a[href*="shopee.com.br"], a[href*="ningposkidi.com"] {
        display:none!important;pointer-events:none!important
      }`;
    (document.head || document.documentElement).appendChild(style);
  };
  install();
  document.addEventListener('DOMContentLoaded', install, {once:true});
})();
