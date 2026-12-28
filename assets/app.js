'use strict';
(() => {
  const $ = id => document.getElementById(id);
  const preset = Array.from(document.querySelectorAll('[data-min]'));
  const rates = Array.from(document.querySelectorAll('[data-rate]'));
  const tabs=['warm','monitor','bench'];
  const modes = {
    warm: {min:30, max:50, target:35, minutes:2, maxMinutes:30, rate:10, times:[1,2,3,4,5]},
    monitor: {min:25, max:42, target:38, minutes:5, maxMinutes:60, times:[1,5,10,15]}
  };
  let reduced=false, mode='warm', phase='ready', previousRatio=-1;
  let tenths=null, thermal=null, previousResult=0, note='', reason='', summary='';
  let deadline=0, paused=0, timeout, firstTemp, peakTemp;
  const config=()=>modes[mode];
  const warming=()=>mode==='warm';
  const valid=(n,min,max)=>Number.isInteger(n) && n>=min && n<=max;
  const total=()=>config().minutes*60000;
  const live=()=>phase!=='ready';
  const canControl=()=>window.Palm && typeof window.Palm.begin==='function' && typeof window.Palm.stop==='function';

  try {
    const saved=JSON.parse(localStorage.getItem('palm.v1')||'{}');
    for (const [key,m] of Object.entries(modes)) {
      const pair=saved[key]||{};
      if (valid(pair.target,m.min,m.max)) m.target=pair.target;
      if (valid(pair.minutes,1,m.maxMinutes)) m.minutes=pair.minutes;
      if (key==='warm' && rates.some(b=>Number(b.dataset.rate)===pair.rate)) m.rate=pair.rate;
    }
  } catch (_) {}

  function save() {
    try {
      localStorage.setItem('palm.v1', JSON.stringify(modes));
    } catch (_) {}
    note='';
    render();
  }

  // Android supplies the measurement, checks and cutoff. This view cannot extend a run.
  let bench=null, restUntil=0, restTimer, lastScore=null;
  try {
    const saved=JSON.parse(localStorage.getItem('palm.score.v1'));
    if (saved && saved.complete && Number.isFinite(saved.rate) && Number.isFinite(saved.share)
        && Array.isArray(saved.samples) && saved.samples.length===16) lastScore=saved;
  } catch (_) {}
  const bars=Array.from({length:16},(_,i)=>{
    const el=document.createElementNS('http://www.w3.org/2000/svg','rect');
    el.setAttribute('x',20*i+3);
    el.setAttribute('width',14);
    el.setAttribute('rx',3);
    $('benchBars').appendChild(el);
    return el;
  });
  const testing=()=>!!(bench && bench.active);
  const celsius=t=>Number.isFinite(t)?(t/10).toFixed(1)+'°C':'—';

  function receiveBenchmark(data) {
    const finished=data && data.complete && !(bench && bench.complete);
    bench=data || null;
    restUntil=performance.now()+(bench && bench.rest || 0);
    if (finished) {
      lastScore=bench;
      try { localStorage.setItem('palm.score.v1', JSON.stringify(bench)); } catch (_) {}
    }
    if (testing()) {
      phase='ready';
      mode='bench';
      note='';
    }
  }

  function renderBenchmark() {
    clearTimeout(restTimer);
    const running=testing(), rest=Math.ceil((restUntil-performance.now())/1000);
    const ready=bench && canControl() && typeof window.Palm.benchmark==='function';
    const blocked=!ready?'等待手机状态':bench.blocked;
    const stopped=bench && bench.reason;
    const reading=(running || stopped || (bench && bench.complete))?bench:lastScore;
    const complete=reading && reading.complete;
    const duration=(bench && bench.duration || 8000)/1000;
    const elapsed=reading && reading.elapsed || 0;
    const remaining=Math.max(0,duration-elapsed/1000);
    const threads=bench?bench.workers+' 线程':'多线程';
    const progress=running?remaining/duration:1;
    $('benchArc').setAttribute('stroke-dasharray',(progress*100)+' 100');
    $('benchTitle').textContent=running?'跑分剩余':complete?'多核渲染速度':stopped?'跑分已中止':'多核渲染测试';
    $('benchValue').textContent=running?remaining.toFixed(1):complete?reading.rate.toFixed(1):stopped?'—':String(duration);
    $('benchUnit').textContent=complete?'百万像素 / 秒':stopped?'无成绩':'秒';
    $('benchDetail').textContent=stopped?stopped+' · 不计成绩'
      : running?threads+' · '+(reading.rate || 0).toFixed(1)+' 百万像素/秒'
      : complete?(bench && bench.complete?'跑分完成':'上次成绩')+' · '+reading.workers+' 线程 · '+duration+' 秒'
      : threads+'并行 · 每秒渲染的像素越多，成绩越高';
    $('benchLabel').textContent='掌温 CPU'+(bench?' · '+bench.cores+' 核平均':'');
    $('benchShare').textContent=reading && elapsed>0 ? reading.share.toFixed(1)+'%':'—';
    bars.forEach((rect,i)=>{
      const value=reading && reading.samples && reading.samples[i] || 0;
      const h=Math.max(2,Math.min(60,value*0.6));
      rect.setAttribute('y',60-h);
      rect.setAttribute('height',h);
      rect.setAttribute('fill',value>0?'#e85720':'#ebe2d5');
    });
    $('benchTemp').textContent=celsius(tenths);
    $('benchPeakLabel').firstChild.textContent=reading?'最高温度 ':'停止温度 ';
    $('benchPeak').textContent=reading?celsius(reading.peak):'35°C';
    $('benchButton').disabled=!running && (!!blocked || rest>0);
    $('benchButton').classList.toggle('running',running);
    $('benchButton').textContent=running?'停止跑分':rest>0?'冷却中 · '+rest+' 秒':reading?'再次跑分':'开始跑分';
    const hint=running?'升温 1°C 即停 · 切到后台自动结束'
      : blocked || (complete?'每格 0.5 秒 · 仅统计掌温主进程':'断开电源后测试 · 温度达到 35°C 即停');
    $('benchNote').classList.toggle('blocked',!running && !!blocked);
    if ($('benchNote').textContent!==hint) $('benchNote').textContent=hint;
    if (!running && rest>0) restTimer=setTimeout(renderBenchmark,Math.min(1000,Math.max(1,restUntil-performance.now())));
  }

  $('benchButton').onclick=()=>{
    if (mode!=='bench' || !canControl()) return;
    if (testing()) window.Palm.stop();
    else if (!live() && bench && !bench.blocked && restUntil<=performance.now()
        && typeof window.Palm.benchmark==='function') window.Palm.benchmark();
  };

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
    if (mode==='bench' || phase!=='ready' || !e.isPrimary) return;
    $('scale').setPointerCapture(e.pointerId);
    setFromArc(e);
  };
  $('scale').onpointermove = e => {
    if (phase==='ready' && $('scale').hasPointerCapture(e.pointerId)) setFromArc(e);
  };
  const clock = seconds => String(Math.floor(seconds/60)).padStart(2,'0')+':'+String(seconds%60).padStart(2,'0');

  function monitorSummary() {
    return '起始 '+(firstTemp/10).toFixed(1)+'°C · 最高 '+(peakTemp/10).toFixed(1)+'°C';
  }
  function stopMonitor(message) {
    clearTimeout(timeout);
    phase='ready';
    note=message+' · '+monitorSummary();
    render();
  }
  function checkMonitor() {
    if (mode!=='monitor' || !live()) return;
    if (tenths===null) return stopMonitor('无法获取电池温度');
    if (phase==='paused') return;
    peakTemp=Math.max(peakTemp,tenths);
    if (thermal!==null && thermal>=3) return stopMonitor('系统报告过热，请停止使用');
    if (tenths>=config().target*10) return stopMonitor('已达到提醒值');
    if (performance.now()>=deadline) stopMonitor('监测到时');
  }

  // This clock renders the countdown only. Android owns the display and the cutoff.
  function tick() {
    clearTimeout(timeout);
    if (!live()) return;
    const left=phase==='paused'?paused:Math.max(0,deadline-performance.now());
    $('remaining').textContent=clock(Math.ceil(left/1000));
    $('progress').value=1-left/total();
    if (phase==='paused') return;
    if (left<=0) {
      if (!warming()) return checkMonitor();
      if (canControl()) window.Palm.stop();
      return;
    }
    timeout=setTimeout(tick, Math.min(1000,left)+2);
  }

  function unavailable() {
    if (!warming()) return tenths===null?'等待 Android 电池读数':'';
    if (!canControl()) return '请在手机安装掌温后使用';
    if (reason) return reason;
    if (tenths===null || thermal===null) return '尚未获取完整的温度信息';
    if (tenths>=config().target*10) return '电池已达到所设上限';
    return '';
  }

  function render() {
    const m=config(), heat=warming(), active=live(), running=phase==='running';
    document.body.classList.toggle('illuminated',heat && active);
    document.body.classList.toggle('testing',mode==='bench');
    $('benchPanel').hidden=mode!=='bench';
    for (const key of tabs) {
      $(key).setAttribute('aria-pressed',String(mode===key));
      $(key).disabled=(active || testing()) && mode!==key;
    }
    $('info').disabled=(heat && active) || testing();
    if (mode==='bench') {
      clearTimeout(timeout);
      return renderBenchmark();
    }
    clearTimeout(restTimer);
    const blocked=unavailable();
    const performanceMode=heat && m.rate===30;
    $('field').textContent=active?'当前电池温度':heat?'电池温度上限':'电池提醒值';
    $('low').textContent=m.min+'°';
    $('high').textContent=m.max+'°';
    const value=active && tenths!==null ? tenths/10 : m.target;
    $('number').textContent=active ? value.toFixed(1) : String(value);
    $('readout').classList.toggle('compact',active);
    paint(value,m.min);
    $('status').textContent=active ? (heat?'绘图中 · 上限 ':running?'监测中 · 提醒 ':'已暂停 · 提醒 ')+m.target+'°C'
      : performanceMode && !blocked && tenths>=350 ? '已达 35°C，将按标准档启动'
      : heat?'达到上限后停止':'达到设定值时提醒';
    $('stepper').hidden=$('minutes').hidden=active;
    $('remaining').hidden=$('track').hidden=!active;
    $('minus').disabled=m.target<=m.min;
    $('plus').disabled=m.target>=m.max;
    $('durationTitle').textContent=active?'计时进度':'定时时长';
    $('duration').textContent=(active?'共 ':'')+m.minutes+' 分钟';
    preset.forEach((b,i)=>{
      const time=m.times[i];
      b.hidden=!time;
      if (!time) return;
      b.dataset.min=String(time);
      b.textContent=time+' 分';
      b.setAttribute('aria-pressed',String(time===m.minutes));
    });
    $('custom').setAttribute('aria-pressed',String(!m.times.includes(m.minutes)));
    $('start').hidden=heat && active;
    $('stop').hidden=!active;
    $('stop').classList.toggle('full',heat);
    $('stop').textContent=heat?'停止微暖':'结束';
    $('action').textContent=heat?'开启微暖':running?'暂停':active?'继续监测':'开始监测';
    $('start').disabled=!active && !!blocked;
    $('playIcon').toggleAttribute('hidden',running);
    $('pauseIcon').toggleAttribute('hidden',!running);
    $('trend').hidden=!active;
    if (active) $('trend').textContent=heat?summary:monitorSummary();
    $('report').hidden=!note;
    $('report').textContent=note;
    $('pace').hidden=!heat || active;
    rates.forEach(b=>b.setAttribute('aria-pressed',String(Number(b.dataset.rate)===modes.warm.rate)));
    $('instruction').hidden=!heat || !active;
    $('instruction').textContent=reduced?'已自动降低绘图负载'
      : (performanceMode?'性能档运行中':'CPU 正在绘图')+'，请勿遮盖或贴肤取暖';
    const hint=(!active && blocked) || (
      !heat ? '电池温度不同于机身表面温度 · 仅前台提醒'
      : performanceMode && !active ? '性能档限前 60 秒 · 升温 1°C 降档，2°C 即停'
      : '电池升温 2°C 即停 · 手机发烫请立即停用');
    if ($('note').textContent!==hint) $('note').textContent=hint;
    $('note').classList.toggle('blocked',!active && !!blocked);
    tick();
  }

  function pause() {
    if (testing()) {
      if (canControl()) window.Palm.stop();
      return;
    }
    if (phase!=='running') return;
    if (warming()) {
      if (canControl()) window.Palm.stop();
      return;
    }
    checkMonitor();
    if (phase!=='running') return;
    paused=Math.max(0,deadline-performance.now());
    phase='paused';
    render();
  }
  $('start').onclick=()=>{
    if (phase==='running') return pause();
    if (unavailable()) return;
    note='';
    if (warming()) {
      window.Palm.begin(config().target,config().minutes,config().rate);
      return;
    }
    if (phase==='ready') firstTemp=peakTemp=tenths;
    deadline=performance.now()+(phase==='paused'?paused:total());
    phase='running';
    checkMonitor();
    render();
  };
  $('stop').onclick=()=>{
    if (warming()) {if (canControl()) window.Palm.stop();}
    else stopMonitor('已结束监测');
  };
  for (const key of tabs) $(key).onclick=()=>{
    if (!live() && !testing()) {mode=key;note='';render();}
  };
  $('minus').onclick=()=>{if(config().target>config().min){config().target--;save();}};
  $('plus').onclick=()=>{if(config().target<config().max){config().target++;save();}};
  preset.forEach(b=>b.onclick=()=>{config().minutes=Number(b.dataset.min);save();});
  rates.forEach(b=>b.onclick=()=>{
    if (!warming() || live()) return;
    modes.warm.rate=Number(b.dataset.rate);
    save();
  });
  $('custom').onclick=()=>{
    if (live()) return;
    $('amount').max=config().maxMinutes;
    $('minuteLimit').textContent=config().maxMinutes;
    $('amount').value=config().minutes;
    $('picker').showModal();
    $('amount').focus();
    $('amount').select();
  };
  $('cancel').onclick=()=>$('picker').close();
  $('confirm').onclick=()=>{
    if (live() || !$('amount').reportValidity()) return;
    const v=$('amount').valueAsNumber;
    if (!valid(v,1,config().maxMinutes)) return;
    config().minutes=v;
    $('picker').close();
    save();
  };
  $('amount').onkeydown=e=>{if(e.key==='Enter') $('confirm').click();};
  $('info').onclick=()=>$('about').showModal();
  $('understood').onclick=()=>$('about').close();

  window.palmSuspend=pause;
  document.addEventListener('visibilitychange',()=>{if(document.hidden) pause();});
  window.palmDevice=(model,temp,cpu,level,display)=>{
    tenths=valid(temp,-500,1200)?temp:null;
    thermal=valid(level,0,6)?level:null;
    $('model').textContent=model;
    $('battery').textContent=tenths===null?'—':(tenths/10).toFixed(1)+' °C';
    $('cpu').textContent=Number.isFinite(cpu)?cpu.toFixed(1)+' %':'—';
    $('system').textContent='系统热状态 · '+(['正常','轻度限制','中度限制','严重限制','临界','紧急','关机'][thermal]||'暂不可用');
    receiveBenchmark(display.bench);
    reason=display.blocked;
    reduced=!!display.reduced;
    if (display.active) {
      mode='warm';
      phase='running';
      config().target=display.limit;
      config().minutes=display.minutes;
      summary=display.summary;
      deadline=performance.now()+display.left;
      note='';
    } else if (warming()) {
      phase='ready';
      if (previousResult!==display.seq) note=display.result;
    }
    previousResult=display.seq;
    checkMonitor();
    render();
  };
  render();
})();
