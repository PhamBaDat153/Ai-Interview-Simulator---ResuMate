// Gửi đánh giá về kết quả AI rồi thay form bằng lời cảm ơn.
document.querySelectorAll('[data-feedback]').forEach(form => {
    const error = form.querySelector('[data-feedback-error]');
    let sending = false;

    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (sending) return;
        sending = true;
        error.textContent = '';

        try {
            const response = await fetch(form.action, { method: 'POST', body: new FormData(form, event.submitter) });

            if (!response.ok) {
                const body = await response.json().catch(() => ({}));
                throw new Error(body.error);
            }

            const thanks = document.createElement('p');
            thanks.className = 'panel feedback';
            thanks.tabIndex = -1;
            thanks.textContent = 'Đã gửi. Cảm ơn bạn đã góp ý.';
            form.replaceWith(thanks);
            thanks.focus();
        } catch (problem) {
            error.textContent = problem instanceof TypeError || !problem.message
                ? 'Chưa gửi được. Hãy thử lại.' : problem.message;
        } finally {
            sending = false;
        }
    });
});
