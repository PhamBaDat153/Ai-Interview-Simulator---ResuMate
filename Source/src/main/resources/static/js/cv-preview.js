// Xem trước CV mặc định. Chỉ tải file khi người dùng mở khung xem.
const dialog = document.querySelector('[data-cv-dialog]');

if (dialog) {
    const frame = dialog.querySelector('iframe');

    document.querySelector('[data-cv-open]').addEventListener('click', () => {
        if (!frame.getAttribute('src')) frame.src = frame.dataset.src;
        dialog.showModal();
    });

    // Bấm vào nền tối bên ngoài thì đóng.
    dialog.addEventListener('click', event => { if (event.target === dialog) dialog.close(); });
}
