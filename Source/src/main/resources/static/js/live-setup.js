// Trang thiết lập phỏng vấn: ô CV / JD, bản tóm tắt cập nhật trực tiếp, ẩn/hiện giọng đọc.
import { initDocForm } from './doc-input.js';

const form = document.querySelector('[data-setup-form]');
const countInput = form.elements.questionCount;
const countOutput = form.querySelector('[data-count-output]');
const voiceField = form.querySelector('[data-voice-field]');
const summary = name => form.querySelector(`[data-summary="${name}"]`);

const chosen = name => form.querySelector(`input[name="${name}"]:checked`);
const chosenLabel = name => chosen(name)?.parentElement.querySelector('[data-label], span')?.textContent.trim() ?? '';

function updateConfig() {
    const count = Number(countInput.value);
    const minutes = count * Number(form.dataset.minutesPerQuestion);

    countOutput.textContent = `${count} câu`;
    voiceField.hidden = chosen('mode')?.value !== 'VOICE';

    summary('mode').textContent = chosenLabel('mode');
    summary('content').textContent = `${chosenLabel('level')}, ${chosenLabel('interviewType')}, mức ${chosenLabel('difficulty').toLowerCase()}`;
    summary('pace').textContent = `${count} câu, tối đa ${minutes} phút`;
    summary('language').textContent = chosenLabel('language');
}

function updateDocs(docs) {
    for (const [id, doc] of Object.entries(docs)) {
        const text = doc.describe();
        summary(id).textContent = text ?? 'Chưa có';
        summary(id).classList.toggle('is-missing', !text);
    }
}

form.addEventListener('input', updateConfig);
updateConfig();
initDocForm(form, { onChange: updateDocs });
