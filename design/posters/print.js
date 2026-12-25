// 只遮盖地址、署名和系统状态栏。封面、歌词和平台图标在出图前处理。
async function prepare(key,src) {
  const image=img(src)
  await image.decode()
  const canvas=document.createElement('canvas')
  canvas.width=image.width; canvas.height=image.height
  canvas.getContext('2d').drawImage(image,0,0)
  mask(canvas,key)
  return canvas
}

function mask(canvas,key) {
  const g=canvas.getContext('2d'), {width:w,height:h}=canvas
  const k=w/(key.startsWith('t-') ? 2560 : w>h ? 1600 : 390)
  g.save(); g.scale(k,k)
  function hideAddress(x,y,width,height) {
    g.drawImage(canvas,x*k,(y+height)*k,width*k,k,x,y,width,height)
  }
  switch(key) {
    case 'd-settings': hideAddress(524,733,320,21);break
    case 'm-settings': hideAddress(84,726,240,19);break
    case 'd-speaker':case 'd-speakers':
      g.drawImage(canvas,710*k,982*k,180*k,k,710,984,180,16)
      break
    // 电视返回键和状态栏有重叠，只用下方的底色补两角，保留整幅 16∶9 画面。
    case 't-play':case 't-home':case 't-charts':
      hideAddress(0,0,88,44); hideAddress(2390,0,126,44)
      break
  }
  g.restore()
}
