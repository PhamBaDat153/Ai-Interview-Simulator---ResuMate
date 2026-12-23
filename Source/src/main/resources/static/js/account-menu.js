// Menu tài khoản trên thanh điều hướng: đóng khi bấm ra ngoài, nhấn Esc hoặc chuyển focus đi nơi khác.
const menu = document.querySelector('[data-account-menu]');

if (menu) {
    const closeIfOutside = event => { if (!menu.contains(event.target)) menu.open = false; };

    document.addEventListener('click', closeIfOutside);
    document.addEventListener('focusin', closeIfOutside);
    document.addEventListener('keydown', event => {
        if (event.key !== 'Escape' || !menu.open) return;
        menu.open = false;
        menu.querySelector('summary').focus();
    });
}
