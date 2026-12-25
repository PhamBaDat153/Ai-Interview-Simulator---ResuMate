// Trang thiết lập phỏng vấn: ô CV / JD, bản tóm tắt cập nhật trực tiếp, thử micro khi chọn giọng nói.
import { initMicCheck } from './audio/mic-check.js';
import { initDocForm } from './doc-input.js';

const form = document.querySelector('[data-setup-form]');
const countInput = form.elements.questionCount;
const countOutput = form.querySelector('[data-count-output]');
const voiceField = form.querySelector('[data-voice-field]');
const coachingAvailable = Boolean(form.elements.style);
const moreHint = form.querySelector('[data-more-hint]');
const simulationFields = form.querySelectorAll('[data-simulation-field]');
const DEFAULT_COUNT = { SIMULATION: 5, COACHING: 3 };
const formMessage = form.querySelector('[data-form-message]');
const summary = name => form.querySelector(`[data-summary="${name}"]`);

const MIC_SUMMARY = { idle: 'Chưa thử', pending: 'Đang thử', ok: 'Hoạt động tốt', error: 'Chưa dùng được' };
// Không có khi quản trị viên đang tạm đóng phỏng vấn bằng giọng nói.
const micPanel = form.querySelector('[data-mic-check]');
const mic = micPanel && initMicCheck(micPanel, state => {
    summary('mic').textContent = MIC_SUMMARY[state];
    summary('mic').classList.toggle('is-missing', state === 'error');
});

const chosen = name => form.querySelector(`input[name="${name}"]:checked`);
const chosenLabel = name => chosen(name)?.parentElement.querySelector('[data-label], span')?.textContent.trim() ?? '';

const usesVoice = () => chosen('mode')?.value === 'VOICE';

function updateConfig() {
    const coaching = chosen('style')?.value === 'COACHING';
    // Trình duyệt tự kéo giá trị về trong khoảng mới khi đổi max.
    countInput.max = coaching ? form.dataset.coachingMax : form.dataset.maxQuestions;

    const count = Number(countInput.value);
    const minutes = count * Number(coaching ? form.dataset.coachingMinutes : form.dataset.minutesPerQuestion);

    countOutput.textContent = `${count} câu`;
    const voice = usesVoice();
    voiceField.hidden = !voice;
    form.querySelector('[data-mic-summary]').hidden = !voice;

    if (mic) {
        micPanel.hidden = !voice;
        if (!voice) mic.stop();
    }

    simulationFields.forEach(field => { field.hidden = coaching; });
    moreHint.textContent = coaching ? 'Phong cách, giọng đọc' : 'Phong cách, câu hỏi đào sâu, nhận xét, giọng đọc';
    if (coachingAvailable) summary('style').textContent = chosenLabel('style');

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

form.addEventListener('input', event => {
    formMessage.hidden = true;
    if (event.target.name === 'style') countInput.value = DEFAULT_COUNT[event.target.value];
    updateConfig();
});
form.querySelector('[data-use-text]')?.addEventListener('click', () => {
    const text = form.querySelector('input[name="mode"][value="TEXT"]');
    text.checked = true;
    text.focus();
    formMessage.hidden = true;
    updateConfig();
});
updateConfig();

initDocForm(form, {
    onChange: updateDocs,
    // Micro hỏng thì báo ngay, đừng để AI soạn xong câu hỏi người dùng mới biết.
    async beforeSubmit() {
        if (!mic || !usesVoice() || await mic.verify() || !usesVoice()) return null;
        micPanel.scrollIntoView({ block: 'center' });
        return 'Micro chưa dùng được. Hãy sửa theo hướng dẫn ở phần thử micro, hoặc chuyển sang nhắn tin.';
    },
});
