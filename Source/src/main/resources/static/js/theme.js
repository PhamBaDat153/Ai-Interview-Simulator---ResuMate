// Giao diện sáng / tối. Nạp đồng bộ trong <head> để trang không nháy sai màu khi mở.
// Chưa chọn thì theo cài đặt của máy; đã chọn thì ghi nhớ trong localStorage.
(() => {
    const KEY = 'resumate-theme';
    const root = document.documentElement;
    const systemLight = window.matchMedia('(prefers-color-scheme: light)');

    const saved = () => {
        try {
            return localStorage.getItem(KEY);
        } catch {
            return null;   // Trình duyệt chặn lưu trữ: vẫn đổi được, chỉ không ghi nhớ.
        }
    };

    const apply = theme => {
        root.dataset.theme = theme;
        document.querySelector('meta[name="theme-color"]')
            ?.setAttribute('content', theme === 'light' ? '#e3e9f0' : '#0b132b');
        document.querySelectorAll('[data-theme-toggle]').forEach(button => {
            const label = theme === 'light' ? 'Chuyển sang giao diện tối' : 'Chuyển sang giao diện sáng';
            button.setAttribute('aria-label', label);
            button.title = label;
        });
    };

    const preferred = () => {
        const choice = saved();
        return choice === 'light' || choice === 'dark' ? choice : (systemLight.matches ? 'light' : 'dark');
    };

    apply(preferred());
    document.addEventListener('DOMContentLoaded', () => apply(preferred()));
    systemLight.addEventListener('change', () => apply(preferred()));
    window.addEventListener('storage', event => { if (event.key === KEY) apply(preferred()); });

    document.addEventListener('click', event => {
        if (!event.target.closest('[data-theme-toggle]')) return;
        const next = root.dataset.theme === 'light' ? 'dark' : 'light';
        apply(next);
        try {
            localStorage.setItem(KEY, next);
        } catch {
            // Không lưu được thì chỉ áp dụng cho trang hiện tại.
        }
    });
})();
