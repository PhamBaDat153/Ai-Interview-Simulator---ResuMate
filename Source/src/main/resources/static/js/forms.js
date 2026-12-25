// Hành vi nhỏ dùng chung cho mọi trang. Trang không chứa mã viết thẳng trong HTML vì Content-Security-Policy chặn chúng.

// Hỏi lại trước khi gửi form không hoàn tác được.
document.addEventListener('submit', event => {
    const question = event.target.dataset.confirm;
    if (question && !confirm(question)) event.preventDefault();
});

// Bấm nút gửi hai lần liền chỉ gửi một lần. Gửi lại được khi quay lại bằng nút Back,
// hoặc sau mười giây, phòng khi người dùng đã bấm dừng tải trang.
const sent = new Map();

document.addEventListener('submit', event => {
    if (event.defaultPrevented || event.target.method === 'dialog') return;
    if (Date.now() - (sent.get(event.target) ?? 0) < 10_000) event.preventDefault();
    else sent.set(event.target, Date.now());
});
window.addEventListener('pageshow', () => sent.clear());

// Chọn file xong thì gửi luôn.
document.addEventListener('change', event => {
    const input = event.target;
    if (!input.matches('[data-auto-submit]') || !input.files.length) return;
    input.form.classList.add('is-uploading');
    input.form.submit();
});

// Ảnh không tải được thì bỏ đi, để lộ phần thay thế nằm bên dưới.
document.querySelectorAll('img[data-optional]').forEach(image => {
    if (image.complete && !image.naturalWidth) image.remove();
    else image.addEventListener('error', () => image.remove());
});
