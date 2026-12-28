'use strict';
(() => {
  const $ = id => document.getElementById(id);
  const preset = Array.from(document.querySelectorAll('[data-min]'));
  const modes = {
    simulation: { min:32, max:50, target:40 },
    monitor: { min:25, max:42, target:38 }
  };
  let mode = 'simulation', minutes = 5, phase = 'ready', lastTime = 0, spent = 0;
  let timeout, connected = false, tenths = null, thermal = null;
  let endMessage = '', previousRatio = -1, firstTemp, peakTemp;
  const config = () => modes[mode];
  const simulation = () => mode === 'simulation';
  const elapsed = () => spent + (phase === 'running' ? Math.max(0, performance.now()-lastTime) : 0);
  const total = () => minutes * 60000;
  const valid = (value,min,max) => Number.isInteger(value) && value>=min && value<=max;

  try {
    const saved = JSON.parse(localStorage.getItem('palm.settings') || '{}');
    if (valid(saved.minutes,1,60)) minutes = saved.minutes;
    for (const [key,m] of Object.entries(modes)) {
      if (valid(saved[key],m.min,m.max)) m.target = saved[key];
    }
  } catch (_) { /* Storage is optional for a local preview. */ }

  function save() {
    try {
      localStorage.setItem('palm.settings', JSON.stringify({
        minutes, simulation:modes.simulation.target, monitor:modes.monitor.target
      }));
    } catch (_) {}
    endMessage = '';
    render();
  }

  function point(ratio, radius) {
    const angle = (-128 + 256*ratio) * Math.PI/180;
    return [160+Math.sin(angle)*radius, 150-Math.cos(angle)*radius];
  }
  const ticks = Array.from({length:73}, (_,i) => {
    const tick = document.createElementNS('http://www.w3.org/2000/svg','path');
    const major = i%6===0;
    tick.setAttribute('d','M'+point(i/72,major?121:129)+'L'+point(i/72,142));
    tick.setAttribute('stroke-width',major?'3.8':'2.8');
    $('ticks').appendChild(tick);
    return tick;
  });
  function paint(value, floor) {
    const ratio = Math.max(0,Math.min(1,(value-floor)/(config().max-floor)));
    if (previousRatio === ratio) return;
    previousRatio = ratio;
    ticks.forEach((t,i) => {
      const color = i/72>ratio ? '#ddd6cc' : 'hsl('+(35-i*0.33)+',90%,'+(62-i*0.126)+'%)';
      t.setAttribute('stroke',color);
    });
    const [x,y] = point(ratio,136);
    $('handle').setAttribute('cx',x);
    $('handle').setAttribute('cy',y);
  }

  // Touch only the arc, leaving the central readout free for scrolling.
  function setFromArc(e) {
    const rect = $('scale').getBoundingClientRect();
    const x = (e.clientX-rect.left)*320/rect.width-160;
    const y = (e.clientY-rect.top)*256/rect.height-150;
    const angle = Math.atan2(x,-y)*180/Math.PI;
    if (Math.hypot(x,y)<100 || Math.abs(angle)>140) return;
    const m=config(), fraction=Math.max(0,Math.min(1,(angle+128)/256));
    const next = Math.round(m.min+(m.max-m.min)*fraction);
    if (next!==m.target) {m.target=next;save();}
  }
  $('scale').onpointerdown = e => {
    if (phase!=='ready' || !e.isPrimary) return;
    $('scale').setPointerCapture(e.pointerId);
    setFromArc(e);
  };
  $('scale').onpointermove = e => {
    if (phase==='ready' && $('scale').hasPointerCapture(e.pointerId)) setFromArc(e);
  };
  const clock = seconds => String(Math.floor(seconds/60)).padStart(2,'0')+':'+String(seconds%60).padStart(2,'0');
  // A scripted curve for visual demonstration only. It never uses hardware feedback.
  function curve(ms) {
    const ramp = Math.min(1,ms/Math.min(35000,total()/3));
    return 26+(config().target-26)*(1-Math.pow(1-ramp,2));
  }
  function displayTime() {
    const ms = Math.min(elapsed(),total());
    const live = phase!=='ready';
    const value = !live ? config().target : simulation() ? curve(ms) : tenths/10;
    const floor = live && simulation() ? 26 : config().min;
    $('number').textContent = live ? value.toFixed(1) : String(value);
    $('readout').classList.toggle('compact', live);
    $('low').textContent = floor+'°';
    $('high').textContent = config().max+'°';
    paint(value,floor);
    if (!live) return;
    $('remaining').textContent = clock(Math.ceil((total()-ms)/1000));
    $('progress').value = ms/total();
    const label = phase==='paused' ? '已暂停' : simulation() ?
      (value.toFixed(1)===config().target.toFixed(1) ? '模拟恒温' : '模拟升温') : '监测中';
    $('status').textContent = label+' · '+(simulation()?'目标 ':'提醒 ')+config().target+'°C';
  }
  function render() {
    const m=config(), sim=simulation(), live=phase!=='ready', running=phase==='running';
    for (const key of Object.keys(modes)) {
      $(key).setAttribute('aria-pressed',String(mode===key));
      $(key).disabled = live && mode!==key;
    }
    $('field').textContent = sim ? (live?'模拟温度':'模拟目标') : (live?'电池温度':'电池提醒值');
    if (!live) $('status').textContent = sim ? '仅演示，不加热手机' : '达到设定值时提醒';
    $('stepper').hidden = $('minutes').hidden = live;
    $('remaining').hidden = $('track').hidden = $('stop').hidden = !live;
    $('minus').disabled = m.target<=m.min;
    $('plus').disabled = m.target>=m.max;
    $('durationTitle').textContent = live ? '计时进度' : '定时时长';
    $('duration').textContent = (live?'共 ':'')+minutes+' 分钟';
    preset.forEach(b => b.setAttribute('aria-pressed',String(Number(b.dataset.min)===minutes)));
    $('custom').setAttribute('aria-pressed',String(!preset.some(b => Number(b.dataset.min)===minutes)));
    $('action').textContent = running?'暂停':(live?'继续':'开始')+(sim?'模拟':'监测');
    $('start').disabled = !sim && tenths===null;
    $('playIcon').toggleAttribute('hidden',running);
    $('pauseIcon').toggleAttribute('hidden',!running);
    $('trend').hidden=sim || !live;
    if (!sim && live) $('trend').textContent=summary();
    $('report').hidden = !endMessage;
    $('report').textContent = endMessage;
    $('note').textContent = !connected ? (sim?(live?'本次为模拟演示 · 不会加热设备':'点按刻度可调温 · 预览版无实测数据'):'请在 Android 版中读取电池温度')
      : sim ? (live?'仅模拟，不会加热手机 · 离开时暂停':'点按刻度可调温 · 锁屏或离开时暂停')
      : tenths===null ? '系统未提供电池温度' : '电池读数有延迟，无法代表表面温度 · 仅前台提醒';
    displayTime();
  }
  function finish(message) {
    clearTimeout(timeout);
    phase='ready';
    spent=0;
    endMessage=simulation()?message:message+' · '+summary();
    render();
  }
  function summary() {
    return '起始 '+(firstTemp/10).toFixed(1)+'°C · 最高 '+(peakTemp/10).toFixed(1)+'°C';
  }
  function check() {
    if (phase!=='running') return;
    if (!simulation()) {
      if (tenths===null) return finish('无法获取电池温度，已结束监测');
      peakTemp=Math.max(peakTemp,tenths);
      if (thermal!==null && thermal>=3) return finish('系统报告过热，请停止使用并让手机自然降温');
      if (tenths>=config().target*10)
        return finish('电池 '+(tenths/10).toFixed(1)+'°C 已达到提醒值，监测结束');
    }
    if (elapsed()>=total()) finish(simulation()?'模拟已完成 · '+config().target+'°C，'+minutes+' 分钟':'计时结束 · 未收到达到提醒值的读数');
  }
  function tick() {
    check();
    if (phase!=='running') return;
    displayTime();
    timeout = setTimeout(tick, Math.max(50,1000-(elapsed()%1000)+5));
  }
  function pause() {
    if (phase!=='running') return;
    check();
    if (phase!=='running') return;
    spent=elapsed();
    phase='paused';
    clearTimeout(timeout);
    render();
  }
  $('start').onclick = () => {
    if (phase==='running') return pause();
    if (!simulation() && tenths===null) return;
    endMessage='';
    if (!simulation() && phase==='ready') firstTemp=peakTemp=tenths;
    lastTime=performance.now();
    phase='running';
    check();
    if (phase==='running') { render(); tick(); }
  };
  $('stop').onclick = () => finish(simulation()?'已结束模拟':'已结束监测');
  for (const key of Object.keys(modes)) $(key).onclick = () => {
    if (phase==='ready') {mode=key; endMessage=''; render();}
  };
  $('minus').onclick = () => {if (config().target>config().min) {config().target--;save();}};
  $('plus').onclick = () => {if (config().target<config().max) {config().target++;save();}};
  preset.forEach(b => b.onclick = () => {minutes=Number(b.dataset.min);save();});
  $('custom').onclick = () => {
    $('amount').value=minutes;
    $('picker').showModal();
    $('amount').focus();
    $('amount').select();
  };
  $('cancel').onclick=()=>$('picker').close();
  $('confirm').onclick=() => {
    if (!$('amount').reportValidity()) return;
    const v=$('amount').valueAsNumber;
    if (!valid(v,1,60)) return;
    minutes=v;
    $('picker').close();
    save();
  };
  $('amount').onkeydown=e=>{if(e.key==='Enter') $('confirm').click();};
  $('info').onclick=()=>$('about').showModal();
  $('understood').onclick=()=>$('about').close();

  window.palmSuspend = pause;
  document.addEventListener('visibilitychange', () => {if(document.hidden) pause();});
  window.palmDevice = (model,temp,cpu,level) => {
    const first=!connected, changed=tenths!==temp;
    connected=true;
    tenths=valid(temp,-500,1200)?temp:null;
    thermal=valid(level,0,6)?level:null;
    $('model').textContent=model;
    $('battery').textContent=tenths===null?'—':(tenths/10).toFixed(1)+' °C';
    $('cpu').textContent=Number.isFinite(cpu)?cpu.toFixed(1)+' %':'—';
    $('system').textContent='系统热状态 · '+(['正常','轻度限制','中度限制','严重限制','临界','紧急','关机'][thermal]||'暂不可用');
    if (!simulation() && phase==='paused' && tenths===null) return finish('温度读数中断，监测已结束');
    check();
    if (first || (changed && !simulation())) render();
  };
  render();
})();
