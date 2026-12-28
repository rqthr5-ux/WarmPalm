"""Test the offline page with a spy in place of Android. No hardware controls."""
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[1]
output = root / "output"
output.mkdir(exist_ok=True)
with sync_playwright() as pw:
    browser = pw.chromium.launch(headless=True)
    page = browser.new_page(viewport={"width": 393, "height": 800}, is_mobile=True,
                            has_touch=True, device_scale_factor=1, locale="zh-CN")
    page.set_default_timeout(3500)
    errors, requests = [], []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.on("request", lambda r: requests.append(r.url))
    page.clock.install()
    page.goto((root / "assets/index.html").as_uri())
    page.clock.pause_at(page.evaluate("Date.now()+1000"))
    item = lambda name: page.locator("#" + name)
    text = lambda name: item(name).inner_text()
    click = lambda name: item(name).evaluate("el=>el.click()")

    def bridge():
        page.evaluate("""() => {
            window.calls=[];
            window.Palm={begin:(c,m,r)=>calls.push([c,m,r]),stop:()=>calls.push('stop')};
        }""")

    def inject(temp=307, level=0, cpu=1.25, **state):
        display=dict(active=False, blocked="", seq=0, result="", limit=35, minutes=2,
                     left=120000, summary="起始 30.7°C · 最高 31.0°C · 最后 31.0°C")
        display.update(state)
        page.evaluate("([t,l,d,c])=>window.palmDevice('界面测试',t,c,l,d)", [temp,level,display,cpu])

    assert text("number") == "35" and text("battery") == "—"
    assert text("warm") == "CPU 微暖" and item("pace").is_visible()
    assert page.locator('[data-rate="10"]').get_attribute("aria-pressed") == "true"
    assert item("start").is_disabled()
    performance = page.locator('[data-rate="30"]')
    performance.evaluate("el=>el.click()")
    page.reload()
    bridge()
    inject(cpu=232.25)
    assert performance.get_attribute("aria-pressed")=="true"
    assert text("cpu")=="232.3 %" and "单核" in page.locator(".cpu-label").inner_text()
    assert "60 秒" in text("note") and "2°C" in text("note")
    for w,h in [(320,640),(340,670),(360,741),(371,744),(393,800),(412,890),(448,920)]:
        page.set_viewport_size(dict(width=w,height=h))
        assert page.evaluate("document.body.scrollWidth <= innerWidth && document.body.scrollHeight <= innerHeight"), (w,h)
        assert page.locator("#minutes button:visible").evaluate_all(
            "bs=>bs.length===6 && bs.every(b=>b.offsetTop===bs[0].offsetTop && b.scrollWidth<=b.clientWidth)")
        assert page.locator("#pace button:visible").evaluate_all(
            "bs=>bs.length===4 && bs.every(b=>b.offsetTop===bs[0].offsetTop && b.scrollWidth<=b.clientWidth)")
        assert page.locator(".cpu-label").evaluate("el=>el.offsetHeight<24 && el.scrollWidth<=el.clientWidth"), (w,h)
    page.set_viewport_size(dict(width=393,height=800))
    click("start")
    assert page.evaluate("calls")==[[35,2,30]]
    inject(309,active=True)
    assert "性能" in text("instruction") and text("number")=="30.9"
    inject(312,active=True,left=60000,reduced=True)
    assert "降低" in text("instruction") and text("remaining")=="01:00"
    inject(350)
    assert item("start").is_disabled() and "标准档" not in text("status")
    click("plus")
    assert "标准档" in text("status") and item("start").is_enabled()
    click("minus")
    page.locator('[data-rate="10"]').evaluate("el=>el.click()")
    inject(blocked="请先断开充电连接")
    assert item("start").is_disabled() and "充电" in text("note")
    inject(None,None)
    assert item("start").is_disabled()
    inject()
    assert text("battery")=="30.7 °C" and text("cpu")=="1.3 %"
    page.screenshot(path=str(output / "ui-settings-test.png"))
    click("info")
    assert item("about").is_visible()
    click("understood")
    xy=item("scale").bounding_box()
    page.touchscreen.tap(xy["x"]+xy["width"]/2, xy["y"]+xy["height"]*0.06)
    assert text("number")=="40"
    for _ in range(10):
        click("plus")
    assert text("number")=="50" and item("plus").is_disabled()
    page.reload()
    bridge()
    assert text("number")=="50" and item("high").text_content()=="50°"
    inject(500)
    assert item("start").is_disabled()
    inject(499)
    click("start")
    assert page.evaluate("calls")==[[50,2,10]]
    inject()
    for _ in range(20):
        click("minus")
    assert text("number")=="30" and item("minus").is_disabled()
    assert item("start").is_disabled()
    for _ in range(5):
        click("plus")
    assert item("custom").is_visible()
    click("custom")
    assert item("amount").get_attribute("max")=="30" and text("minuteLimit")=="30"
    for value in [0,31,1.5,30]:
        item("amount").evaluate("(el,n)=>el.value=n",value)
        click("confirm")
        assert item("picker").is_visible()==(value!=30)
    assert text("duration")=="30 分钟"
    page.locator('[data-rate="20"]').evaluate("el=>el.click()")
    page.reload()
    bridge()
    inject()
    assert text("duration")=="30 分钟" and item("custom").get_attribute("aria-pressed")=="true"
    click("start")
    assert page.evaluate("calls")==[[35,30,20]]
    inject(307,active=True,minutes=30,left=1800000)
    assert text("remaining")=="30:00" and item("pace").is_hidden()
    page.clock.run_for(3100)
    assert text("remaining")=="29:57"
    inject(317,active=True,minutes=30,left=1796000,reduced=True)
    assert "降低" in text("instruction")
    inject(317,seq=1,blocked="请先断开充电连接",result="已接入电源")
    assert item("start").is_disabled() and text("report")=="已接入电源"
    inject()
    page.locator('[data-rate="5"]').evaluate("el=>el.click()")
    click("start")
    assert page.evaluate("calls.at(-1)")==[35,30,5]
    page.locator('[data-rate="10"]').evaluate("el=>el.click()")
    page.locator('[data-min="5"]').evaluate("el=>el.click()")
    page.reload()
    assert text("duration")=="5 分钟" and text("number")=="35"
    bridge()
    inject()
    page.locator('[data-min="2"]').evaluate("el=>el.click()")
    click("start")
    assert page.evaluate("calls")==[[35,2,10]]
    assert item("stop").is_hidden(), "Only a native acknowledgment may start the countdown"
    inject(310,active=True,left=116000)
    assert item("start").is_hidden() and item("stop").is_visible() and item("monitor").is_disabled()
    assert text("remaining")=="01:56" and text("number")=="31.0"
    assert "绘图中" in text("status")
    assert page.evaluate("getComputedStyle(document.body).backgroundColor")=="rgba(0, 0, 0, 0)"
    page.clock.run_for(3100)
    assert text("remaining")=="01:53" and text("number")=="31.0"
    page.screenshot(path=str(output / "ui-active-test.png"))
    click("stop")
    assert page.evaluate("calls.at(-1)")=="stop"
    inject(310,seq=1,result="已手动停止")
    assert text("report")=="已手动停止" and item("stop").is_hidden()
    click("start")
    inject(310,active=True,left=500,seq=1)
    page.clock.run_for(600)
    assert page.evaluate("calls.at(-1)")=="stop"
    inject(310,seq=2,result="计时结束")
    assert text("report")=="计时结束"
    click("start")
    inject(310,active=True,seq=2)
    page.evaluate("window.palmSuspend()")
    assert page.evaluate("calls.at(-1)")=="stop"
    inject(310,seq=3,result="窗口失去焦点")
    assert text("report")=="窗口失去焦点"
    click("monitor")
    assert text("number")=="38" and item("custom").is_visible()
    assert item("high").text_content()=="42°" and item("pace").is_hidden()
    click("custom")
    assert item("amount").get_attribute("max")=="60" and text("minuteLimit")=="60"
    for value in [0,61,1.5,60]:
        item("amount").evaluate("(el,n)=>el.value=n",value)
        click("confirm")
        assert item("picker").is_visible()==(value!=60)
    assert text("duration")=="60 分钟"
    page.locator('[data-min="1"]:visible').evaluate("el=>el.click()")
    click("start")
    inject(379)
    assert text("number")=="37.9" and text("action")=="暂停"
    page.evaluate("window.palmSuspend()")
    page.clock.run_for(7000)
    assert text("remaining")=="01:00" and text("action")=="继续监测"
    click("start")
    inject(380)
    assert "已达到提醒值" in text("report") and "最高 38.0°C" in text("report")
    inject(320)
    click("start")
    inject(None)
    assert item("start").is_disabled() and "无法获取" in text("report")
    inject(320)
    click("start")
    inject(321,3)
    assert "系统报告过热" in text("report")
    inject(300)
    click("start")
    page.clock.run_for(60100)
    assert "监测到时" in text("report")
    # Synthetic render scores are only used by this WebView regression, never bundled.
    click("bench")
    assert item("benchButton").is_disabled() and item("scale").is_hidden()
    assert item("benchPanel").is_visible()
    page.evaluate("window.Palm.benchmark=()=>calls.push('bench')")
    def trial(**kwargs):
        b=dict(active=False,workers=8,cores=8,duration=8000,rest=0,blocked="")
        b.update(kwargs)
        inject(293,bench=b)
    trial(blocked="系统报告电池过压，已暂停跑分")
    assert item("benchButton").is_disabled() and "过压" in text("benchNote")
    trial(blocked="请先断开充电连接")
    assert item("benchButton").is_disabled() and "充电" in text("benchNote")
    trial()
    assert text("benchValue")=="8" and item("benchButton").is_enabled()
    page.screenshot(path=str(output/"bench-ready-test.png"))
    click("benchButton")
    assert page.evaluate("calls.at(-1)")=="bench" and text("benchButton")=="开始跑分"
    results=[78.9,82.5,91.3,96.2,89.4,87.6,92.9,88.6,94.4,92.1,85.0,87.2,89.1,88.5,93.1,91.2]
    trial(active=True,elapsed=3500,share=88.3,rate=120.5,samples=results[:7],peak=294)
    assert item("warm").is_disabled() and item("monitor").is_disabled() and item("info").is_disabled()
    assert text("benchValue")=="4.5" and text("benchShare")=="88.3%"
    assert text("benchButton")=="停止跑分" and "29.4°C" in text("benchThermal")
    assert page.locator("#benchBars rect").count()==16
    page.screenshot(path=str(output/"bench-active-test.png"))
    click("benchButton")
    assert page.evaluate("calls.at(-1)")=="stop"
    trial(reason="已手动停止",rest=60000,peak=294)
    assert "不计成绩" in text("benchDetail") and item("benchButton").is_disabled()
    assert item("warm").is_enabled()
    page.clock.run_for(60100)
    assert item("benchButton").is_enabled()
    trial(active=True,elapsed=1500,share=87.6,rate=110.6,samples=results[:3],peak=293)
    count=page.evaluate("calls.length")
    page.evaluate("window.palmSuspend()")
    assert page.evaluate("calls.length")==count+1 and page.evaluate("calls.at(-1)")=="stop"
    trial(complete=True,elapsed=8000,share=90.3,rate=136.8,peak=295,samples=results,rest=60000)
    assert text("benchValue")=="136.8" and "百万像素" in text("benchUnit")
    assert text("benchShare")=="90.3%" and "冷却" in text("benchButton")
    assert "跑分完成" in text("benchDetail")
    page.screenshot(path=str(output/"bench-complete-test.png"))
    for w,h in [(320,640),(340,670),(360,720),(375,730),(393,800),(412,890),(448,920)]:
        page.set_viewport_size(dict(width=w,height=h))
        assert page.evaluate("document.body.scrollWidth <= innerWidth && document.body.scrollHeight <= innerHeight"),(w,h)
        assert page.locator(".switch button").evaluate_all(
            "bs=>bs.length===3 && bs.every(b=>b.scrollWidth<=b.clientWidth)")
    page.reload()
    bridge()
    page.evaluate("window.Palm.benchmark=()=>calls.push('bench')")
    trial(rest=10000)
    click("bench")
    assert "上次成绩" in text("benchDetail") and text("benchValue")=="136.8"
    assert item("benchButton").is_disabled()
    click("warm")
    assert item("benchPanel").is_hidden() and item("scale").is_visible()
    assert text("number")=="35" and text("duration")=="2 分钟"
    click("start")
    trial()
    inject(300,active=True)
    assert item("bench").is_disabled()
    inject()
    assert not errors, errors
    assert all(url.startswith("file:") for url in requests), requests
    print("PASS: layout, offline assets, dial, bounds, persistence, native acknowledgment, "
          "deadline, interrupt, stop, monitor, sensor loss, threshold, thermal event, CPU benchmark")
    browser.close()
