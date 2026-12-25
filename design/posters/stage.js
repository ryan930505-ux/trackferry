const brand = '../../web/src/assets/brand/'
const art = id => brand+(id==='fish' ? '' : 'presets/')+id+'.webp'
const img = src => Object.assign(new Image(), {src})

async function device(el, shots, missing) {
  const {shot, mascot='fish'} = el.dataset
  const shell=document.createElement('div'), screen=document.createElement('div')
  shell.className='shell'; screen.className='screen'
  if (shots[shot]) screen.append(await prepare(shot,shots[shot]))
  else {
    if (shot) missing.add(shot)
    screen.innerHTML='<div class="placeholder"><img src="'+art(mascot)+'"><span>缺少截图</span></div>'
  }
  if (window.detail) window.detail(el,screen)
  shell.append(screen); el.append(shell)
}

async function stage({shots,key}) {
  const main=document.querySelector('main'), missing=new Set()
  sea(main.dataset)
  for (const el of document.querySelectorAll('.logo')) el.append(img(art('fish')),img(brand+'wordmark.svg'))
  for (const el of document.querySelectorAll('[data-art]')) el.append(img(art(el.dataset.art)))
  if (window.layout) await window.layout(shots,missing)
  for (const el of document.querySelectorAll('tf-device')) {
    if (key) el.dataset.shot=key
    await device(el, shots, missing)
  }
  await Promise.all(Array.from(document.images, i=>i.decode()))
  await document.fonts.ready
  if (key) {
    const el=document.querySelector('tf-device'), ratio=el.offsetHeight/el.offsetWidth
    el.style.width=Math.min(innerWidth*.93,innerHeight*.89/ratio)+'px'
  }
  return [...missing]
}
