// 从远山、月亮到倒影。固定种子，换截图时保留同一片水面。
function sea({ light = '.70', horizon = '.78', moon = '', radius = '.029',
  tint = '#ff9962', sky = '#368997', base = '#061017', day = 0, hills = '' }) {
  const canvas = document.createElement('canvas')
  document.querySelector('main').prepend(canvas)
  const w = canvas.width = innerWidth, h = canvas.height = innerHeight
  const g = canvas.getContext('2d', {willReadFrequently:true})
  const x = w*light, y = Math.round(h*horizon)
  let seed = 2901
  const rand = () => (seed = seed*16807 % 2147483647) / 2147483647
  const noise = Array.from({length:4096}, rand)
  function wave(v) {
    const i = Math.floor(v), t = v-i
    return noise[i&4095] + (noise[(i+1)&4095]-noise[i&4095])*t*t*(3-2*t)
  }
  function halo(cx,cy,rx,ry,color) {
    g.save(); g.translate(cx,cy); g.scale(rx,ry)
    const fill = g.createRadialGradient(0,0,0,0,0,1)
    fill.addColorStop(0,color); fill.addColorStop(1,color.slice(0,7)+'00')
    g.fillStyle=fill; g.fillRect(-1,-1,2,2); g.restore()
  }
  // 从左到右铺天色。用同一道光照亮天际线和海面。
  const gradient = g.createLinearGradient(0,0,w,0), colors = base.split(' ')
  colors.forEach((color,i)=>gradient.addColorStop(i/Math.max(1,colors.length-1),color))
  g.fillStyle=gradient; g.fillRect(0,0,w,h)
  halo(x,y,w*.9,h*1.13,sky)
  halo(x,y,w*.69,h*.42,tint+'72')
  halo(x,y,w*.45,h*.23,tint+'cb')
  halo(x,y,w*.32,h*.085,'#fff4ce')
  for(let i=0;i<w/4;i++) {
    g.fillStyle='rgba(240,249,255,'+rand()*.5+')'
    g.beginPath(); g.arc(w*rand(),y*rand(),rand()**3*w/1400+.35,0,7); g.fill()
  }
  if(moon) {
    const r = w*radius, my = h*moon
    halo(x,my,r*5,r*5,tint+'52'); halo(x,my,r*1.5,r*1.5,tint+'aa')
    g.fillStyle='#ffe5b7'; g.beginPath(); g.arc(x,my,r,0,7); g.fill()
  }
  for(let j=0;j<4;j++) {
    g.fillStyle=hills ? hills+['30','4d','70','ab'][j]
      : ['#17293238','#0c263249','#09212b7d','#061720d0'][j]
    g.beginPath(); g.moveTo(0,y)
    for(let i=0;i<=w;i+=2) {
      const a = i/w*9+j*67, slope = Math.min(1,Math.abs(i-x)/w*3)
      const ridge = wave(a)+wave(a*5)*.28+wave(a*20)*.095+wave(a*90)*.032
      g.lineTo(i,y-h*(4-j)*.046*ridge*slope)
    }
    g.lineTo(w,y); g.fill()
  }
  // 远处波纹密，近处更宽。按波面斜率重采样天空，并给浪尖加高光。
  const photo=g.getImageData(0,0,w,h), p=photo.data
  for(let row=0;row<h;row++) {
    const z=(row-y)/(h-y), length=5+z*78
    for(let i=0;i<w;i++) {
      const index=4*(row*w+i), grain=(rand()-.5)*6
      if(z<0) { for(let c=0;c<3;c++) p[index+c]+=grain; continue }
      const u=i/length, v=900*Math.log(1+z*3)
      const n=wave(u+Math.floor(v)*97)*.5+wave(u*2.5+Math.floor(v*.45)*61)*.35+rand()*.15
      const sample=Math.min(y-1,Math.max(0, Math.floor(y-1-z*y*(.03+n**3*2.7))))
      const from=4*(sample*w+i)
      const sparkle = Math.max(0,n-.68)*730*Math.exp(-(((i-x)/(w*(.045+z*.16)))**2))
      for(let c=0;c<3;c++) p[index+c]=p[from+c]*(.78-.63*z)*(.48+n)+grain+sparkle+2*c
    }
  }
  g.putImageData(photo,0,0)
  if (day) {
    const mist=g.createLinearGradient(0,y,0,h)
    mist.addColorStop(0,'#d6efed'); mist.addColorStop(1,'#6aafb6')
    g.globalAlpha=Number(day); g.fillStyle=mist; g.fillRect(0,y,w,h-y)
  }
}
