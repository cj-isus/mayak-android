'use strict'

// On file:// the portable chat needs no service worker or local server.
if (location.protocol === 'https:' || location.protocol === 'http:') {
  document.querySelectorAll('[data-guest]').forEach(a => { a.href = 'chat/index.html' })
}

const movie = document.querySelector('#movie')
const video = movie.querySelector('video')
const viewer = document.querySelector('#viewer')
const rail = document.querySelector('#rail')
const shots = [...rail.querySelectorAll('.shot')]
const large = viewer.querySelector('#large')
const progress = document.querySelector('.position span')
const arrows = document.querySelectorAll('[data-scroll]')
const fineMotion = matchMedia('(prefers-reduced-motion: no-preference)')
const phone = document.querySelector('.handset')
const zoom = phone.querySelector('.zoom-sound')
const stages = Array.from(document.querySelectorAll('.sequence input'))
const stageImages = Array.from(phone.querySelectorAll('img'))
let group = shots
let selected = 0

for (const modal of [movie, viewer]) {
  modal.querySelector('[data-close]').addEventListener('click', () => modal.close())
  if (!('closedBy' in modal)) {
    modal.addEventListener('click', event => {
      if (event.target !== modal) return
      const box = modal.getBoundingClientRect()
      if (event.clientX < box.left || event.clientX > box.right ||
          event.clientY < box.top || event.clientY > box.bottom) modal.close()
    })
  }
}

// Load the original film only in response to a click. Keep native controls
// for pause, volume, timeline, full-screen and accessibility.
for (const trigger of document.querySelectorAll('[data-play]')) {
  trigger.addEventListener('click', event => {
    if (!movie.showModal || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
    event.preventDefault()
    if (!video.src) video.src = trigger.href
    movie.showModal()
    video.play().catch(() => { /* Native controls remain usable if playback needs another gesture. */ })
  })
}
movie.addEventListener('close', () => {
  video.pause()
  if (video.readyState) video.currentTime = 0
})

function updateRail() {
  const offset = Math.max(0, rail.scrollLeft)
  arrows[0].disabled = offset <= 2
  arrows[1].disabled = offset + rail.clientWidth >= rail.scrollWidth - 2
  progress.style.width = 100 * rail.clientWidth / rail.scrollWidth + '%'
  progress.style.transform = 'translateX(' + 100 * offset / rail.clientWidth + '%)'
}
function shiftRail(direction) {
  const stride = shots[1].getBoundingClientRect().left - shots[0].getBoundingClientRect().left
  const i = Math.round(rail.scrollLeft / stride) + direction
  rail.scrollTo({ left: i * stride, behavior: fineMotion.matches ? 'smooth' : 'auto' })
}
arrows.forEach(button => button.addEventListener('click', () => shiftRail(Number(button.dataset.scroll))))
rail.addEventListener('scroll', updateRail, {passive:true})
if ('ResizeObserver' in window) new ResizeObserver(updateRail).observe(rail)
else window.addEventListener('resize', updateRail)
updateRail()

function slide(index) {
  selected = (index + group.length) % group.length
  const card = group[selected]
  const demo = group === stageImages
  const image = demo ? card : card.querySelector('img')
  if (demo) stages[selected].checked = true
  large.alt = image.alt
  large.src = image.src
  viewer.querySelector('#view-title').textContent = demo
    ? stages[selected].labels[0].textContent : card.querySelector('.caption').textContent.trim()
  viewer.querySelector('#source').textContent = demo ? 'Звуковой чат · 2.1' : card.dataset.source
  viewer.querySelector('#counter').textContent = (selected + 1) + ' / ' + group.length
}
function openImages(images, index) {
  group = images
  slide(index)
  if (viewer.showModal) viewer.showModal()
  else window.location.assign(large.src)
}
zoom.hidden = false
zoom.addEventListener('click', () => openImages(stageImages, stages.findIndex(input => input.checked)))
shots.forEach((shot,index) => shot.addEventListener('click', () => openImages(shots,index)))
viewer.querySelectorAll('[data-step]').forEach(b =>
  b.addEventListener('click', () => slide(selected + Number(b.dataset.step))))
viewer.addEventListener('keydown', e => {
  if (e.key === 'ArrowRight') slide(selected + 1)
  if (e.key === 'ArrowLeft') slide(selected - 1)
})
let start
large.addEventListener('pointerdown', e => {
  if (!e.isPrimary || e.button !== 0) return
  large.setPointerCapture(e.pointerId)
  start = {x:e.clientX,y:e.clientY}
})
large.addEventListener('pointercancel', () => { start = null })
large.addEventListener('pointerup', e => {
  if (!start || !e.isPrimary || !large.hasPointerCapture(e.pointerId)) return
  const dx = e.clientX - start.x
  if (Math.abs(dx) > 40 && Math.abs(dx) > 1.5 * Math.abs(e.clientY - start.y)) slide(selected + (dx < 0 ? 1 : -1))
  start = null
})
viewer.addEventListener('close', () => {
  if (group === stageImages) {
    zoom.focus({preventScroll:true})
    return
  }
  shots[selected].focus({preventScroll:true})
  const box = shots[selected].getBoundingClientRect()
  const viewport = rail.getBoundingClientRect()
  if (box.left < viewport.left || box.right > viewport.right) rail.scrollLeft += box.left - viewport.left - 6
})
