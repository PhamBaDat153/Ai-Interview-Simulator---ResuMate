// Form soạn tin tuyển dụng: nhờ AI tách mô tả công việc thành từng yêu cầu rồi điền vào form để người dùng sửa.
const form = document.querySelector('[data-job-form]');
const button = form.querySelector('[data-structure]');
const status = form.querySelector('[data-structure-status]');
const warnings = form.querySelector('[data-warnings]');
const { title, description, mustHave, niceToHave, aiSuggestion } = form.elements;

const WARNING_NAMES = {
    VAGUE: 'Quá chung chung',
    DISCRIMINATORY: 'Có thể phân biệt đối xử',
    CONTRADICTORY: 'Mâu thuẫn',
};

const linesOf = (requirements, kind) =>
    requirements.filter(item => item.kind === kind).map(item => item.text).join('\n');

function showStatus(message, failed = false) {
    status.textContent = message;
    status.classList.toggle('is-error', failed);
}

function showWarnings(items) {
    warnings.replaceChildren(...items.map(item => {
        const row = document.createElement('li');
        const name = document.createElement('strong');
        const quote = document.createElement('q');
        name.textContent = WARNING_NAMES[item.type] ?? 'Nên xem lại';
        quote.textContent = item.quote;
        row.append(name, quote, item.message);
        return row;
    }));
    warnings.hidden = items.length === 0;
}

function fill(result) {
    if (result.title && !title.value.trim()) title.value = result.title;

    const level = result.level && form.querySelector(`input[name=level][value="${CSS.escape(result.level)}"]`);
    if (level) level.checked = true;

    mustHave.value = linesOf(result.requirements, 'MUST');
    niceToHave.value = linesOf(result.requirements, 'NICE');
    aiSuggestion.value = JSON.stringify(result);
    showWarnings(result.warnings ?? []);
}

button.addEventListener('click', async () => {
    const written = mustHave.value.trim() || niceToHave.value.trim();
    if (written && !confirm('Thay các yêu cầu đang có bằng kết quả của AI?')) return;

    const label = button.textContent;
    button.disabled = true;
    button.innerHTML = '<span class="button-spinner"></span>Đang tách';
    showStatus('AI đang đọc mô tả công việc, thường mất vài giây.');

    try {
        const response = await fetch(form.dataset.structureUrl, {
            method: 'POST',
            body: new URLSearchParams({
                title: title.value,
                description: description.value,
                _csrf: form.elements._csrf.value,
            }),
        });
        const result = await response.json();
        if (!response.ok) throw new Error(result.error);

        fill(result);
        showStatus(`Đã tách ${result.requirements.length} yêu cầu. Hãy xem lại từng dòng trước khi lưu.`);
    } catch (error) {
        showStatus(error instanceof TypeError || error instanceof SyntaxError || !error.message
            ? 'Không kết nối được máy chủ. Vui lòng thử lại.' : error.message, true);
    } finally {
        button.disabled = false;
        button.textContent = label;
    }
});
