// Ô nhập CV / mô tả công việc dùng chung: chuyển giữa CV "Đã lưu" (nếu có), "Tải file" và "Dán văn bản".
// Máy chủ ưu tiên văn bản hơn file, nên khi gửi chỉ giữ lại nguồn đang hiển thị.

const MAX_FILE_BYTES = 5 * 1024 * 1024;

const formatNumber = value => value.toLocaleString('vi-VN');
const formatSize = bytes => bytes < 1024 * 1024
    ? `${Math.max(1, Math.round(bytes / 1024))} KB`
    : `${(bytes / 1024 / 1024).toFixed(1)} MB`;

function initDoc(root, onChange) {
    const input = root.querySelector('input[type=file]');
    const drop = root.querySelector('[data-file-drop]');
    const title = root.querySelector('[data-file-title]');
    const help = root.querySelector('[data-file-help]');
    const remove = root.querySelector('[data-file-remove]');
    const textarea = root.querySelector('textarea');
    const saved = root.querySelector('[data-saved-input]');
    const counter = root.querySelector('[data-char-counter]');
    const buttons = [...root.querySelectorAll('[data-source]')];
    const panels = [...root.querySelectorAll('[data-panel]')];
    const defaultTitle = title.textContent;
    const defaultHelp = help.textContent;

    let source = 'file';

    const setSource = next => {
        source = next;
        buttons.forEach(button => button.setAttribute('aria-pressed', String(button.dataset.source === next)));
        panels.forEach(panel => { panel.hidden = panel.dataset.panel !== next; });
        onChange();
    };

    const updateCounter = () => {
        const { length } = textarea.value;
        const limit = textarea.maxLength;
        counter.textContent = limit > 0
            ? `${formatNumber(length)} / ${formatNumber(limit)} ký tự`
            : `${formatNumber(length)} ký tự`;
        counter.classList.toggle('near-limit', limit > 0 && length > limit * 0.9);
        onChange();
    };

    const reset = () => {
        input.value = '';
        drop.classList.remove('has-file', 'has-error', 'dragging');
        title.textContent = defaultTitle;
        help.textContent = defaultHelp;
        remove.hidden = true;
        onChange();
    };

    const reject = message => {
        reset();
        drop.classList.add('has-error');
        help.textContent = message;
    };

    const showFile = () => {
        const file = input.files[0];
        if (!file) return reset();
        if (!/\.(pdf|docx)$/i.test(file.name)) return reject(`"${file.name}" không phải PDF hoặc DOCX. Hãy chọn file khác.`);
        if (file.size > MAX_FILE_BYTES) return reject(`"${file.name}" nặng ${formatSize(file.size)}, vượt quá 5MB. Hãy chọn file nhỏ hơn.`);

        drop.classList.remove('has-error');
        drop.classList.add('has-file');
        title.textContent = file.name;
        help.textContent = formatSize(file.size);
        remove.hidden = false;
        onChange();
    };

    buttons.forEach(button => button.addEventListener('click', () => setSource(button.dataset.source)));
    textarea.addEventListener('input', updateCounter);
    input.addEventListener('change', showFile);
    remove.addEventListener('click', event => { event.preventDefault(); reset(); });

    ['dragenter', 'dragover'].forEach(type => drop.addEventListener(type, event => {
        event.preventDefault();
        drop.classList.add('dragging');
    }));
    ['dragleave', 'drop'].forEach(type => drop.addEventListener(type, event => {
        event.preventDefault();
        drop.classList.remove('dragging');
    }));
    drop.addEventListener('drop', event => {
        if (!event.dataTransfer.files.length) return;
        input.files = event.dataTransfer.files;
        showFile();
    });

    return {
        start() {
            // Có sẵn văn bản (form báo lỗi hoặc phỏng vấn lại) thì mở luôn ô văn bản.
            setSource(textarea.value.trim() ? 'text' : saved ? 'saved' : 'file');
            updateCounter();
            if (input.files.length) showFile();
        },
        isReady: () => source === 'saved' || (source === 'file' ? input.files.length > 0 : textarea.value.trim() !== ''),
        describe() {
            if (!this.isReady()) return null;
            if (source === 'saved') return root.querySelector('[data-saved-name]').textContent;
            return source === 'file' ? input.files[0].name : `Văn bản, ${formatNumber(textarea.value.length)} ký tự`;
        },
        focus: () => (source === 'file' ? input : textarea).focus(),
        lock() {
            textarea.disabled = source !== 'text';
            input.disabled = source !== 'file';
            if (saved) saved.disabled = source !== 'saved';
        },
        unlock() {
            textarea.disabled = false;
            input.disabled = false;
            if (saved) saved.disabled = true;
        },
    };
}

const NAMES = { cv: 'CV', jd: 'mô tả công việc' };

/**
 * Gắn toàn bộ hành vi cho một form có ô CV và/hoặc JD: kiểm tra trước khi gửi, màn hình chờ, khôi phục khi bấm Back.
 */
/** beforeSubmit: kiểm tra thêm trước khi gửi, trả về lời báo lỗi hoặc null nếu gửi được. */
export function initDocForm(form, { onChange = () => {}, beforeSubmit = null } = {}) {
    const overlay = document.querySelector('[data-loading-overlay]');
    const submit = form.querySelector('[data-submit-button]');
    const message = form.querySelector('[data-form-message]');
    const submitLabel = submit.textContent;
    const docs = {};
    let started = false;
    let checked = beforeSubmit === null;
    let checking = false;

    const changed = () => {
        if (!started) return;
        message.hidden = true;
        onChange(docs);
    };

    form.querySelectorAll('[data-doc]').forEach(root => { docs[root.dataset.doc] = initDoc(root, changed); });
    Object.values(docs).forEach(doc => doc.start());
    started = true;
    changed();

    form.addEventListener('submit', async event => {
        if (checking) {
            event.preventDefault();
            return;
        }

        const missing = Object.keys(docs).filter(id => !docs[id].isReady());

        if (missing.length) {
            event.preventDefault();
            message.textContent = `Hãy thêm ${missing.map(id => NAMES[id]).join(' và ')} trước.`;
            message.hidden = false;
            docs[missing[0]].focus();
            return;
        }

        if (!checked) {
            event.preventDefault();
            checking = true;
            const problem = await beforeSubmit();
            checking = false;
            message.textContent = problem ?? '';
            message.hidden = !problem;

            if (!problem) {
                checked = true;
                form.requestSubmit();
            }

            return;
        }

        checked = beforeSubmit === null;

        Object.values(docs).forEach(doc => doc.lock());
        overlay.classList.add('active');
        overlay.setAttribute('aria-hidden', 'false');
        submit.disabled = true;
        submit.innerHTML = '<span class="button-spinner"></span>Đang xử lý';
    });

    // Quay lại bằng nút Back: bỏ trạng thái đang tải.
    window.addEventListener('pageshow', event => {
        if (!event.persisted) return;
        Object.values(docs).forEach(doc => doc.unlock());
        overlay.classList.remove('active');
        overlay.setAttribute('aria-hidden', 'true');
        submit.disabled = false;
        submit.textContent = submitLabel;
    });
}
