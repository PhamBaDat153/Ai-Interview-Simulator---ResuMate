// Đổi quyền hoặc trạng thái của người dùng: hỏi lại, đồng ý thì gửi, không thì trả về giá trị cũ.
document.querySelectorAll('[data-confirm-select]').forEach(select => {
    // Trình duyệt có thể giữ lựa chọn cũ khi tải lại trang.
    const restore = () => select.querySelectorAll('option').forEach(option => { option.selected = option.defaultSelected; });
    restore();
    window.addEventListener('pageshow', restore);

    select.addEventListener('change', () => {
        const option = select.selectedOptions[0];

        if (!confirm(option.dataset.confirm)) {
            restore();
            return;
        }

        select.form.action = option.value;
        select.form.submit();
    });
});
