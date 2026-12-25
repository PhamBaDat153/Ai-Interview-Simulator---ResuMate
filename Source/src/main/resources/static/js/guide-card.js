// Thẻ hướng dẫn ở phòng luyện tập. Trang phỏng vấn thử không có thẻ này nên mọi hàm đều bỏ qua.
const guide = document.querySelector('[data-guide]');
const part = name => guide.querySelector(`[data-guide-${name}]`);

if (guide && window.matchMedia('(max-width: 720px)').matches) {
    guide.open = false;
}

function renderText(name, text) {
    part(name).hidden = !text;
    part(name).querySelector('p').textContent = text || '';
}

export function renderGuide(card, attempt) {
    if (!guide) return;

    const outline = card?.outline || [];
    renderText('goal', card?.goal);
    renderText('focus', card?.focus);
    renderText('starter', card?.starter);

    part('outline').hidden = outline.length === 0;
    part('outline').querySelector('ol').replaceChildren(...outline.map(step => {
        const item = document.createElement('li');
        item.textContent = step;   // Luôn dùng textContent để tránh chèn HTML.
        return item;
    }));

    part('empty').hidden = Boolean(card?.goal || card?.focus || card?.starter || outline.length);
    part('attempt').textContent = attempt ?? '';
}

// Giống CoachingCard.merge ở máy chủ: trường để trống thì giữ nội dung cũ.
export function mergeCard(previous, update) {
    const text = name => (update[name] || '').trim() || previous?.[name] || null;
    const outline = Array.isArray(update.outline) ? update.outline.filter(Boolean).slice(0, 5) : [];

    return {
        goal: text('goal'),
        focus: text('focus'),
        starter: text('starter'),
        outline: outline.length ? outline : previous?.outline || [],
    };
}
