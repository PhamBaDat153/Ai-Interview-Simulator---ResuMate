// Xấp câu hỏi: thẻ trước rời đi, các thẻ sau tiến lên một lớp.
const cards = [...document.querySelectorAll('.deck-card')];
let moving = false;

document.querySelector('[data-deck-next]').addEventListener('click', () => {
    if (moving) return;
    moving = true;

    const front = cards.find(card => card.dataset.depth === '0');
    front.classList.add('is-leaving');
    cards.filter(card => card !== front).forEach(card => {
        card.dataset.depth = Number(card.dataset.depth) - 1;
        card.toggleAttribute('aria-hidden', false);
        if (card.dataset.depth !== '0') card.setAttribute('aria-hidden', 'true');
    });

    setTimeout(() => {
        front.dataset.depth = cards.length - 1;
        front.setAttribute('aria-hidden', 'true');
        front.classList.remove('is-leaving');
        moving = false;
    }, 240);
});
