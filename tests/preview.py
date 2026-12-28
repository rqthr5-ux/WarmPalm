"""Offline UI regression checks. Synthetic device readings never go into the shipped app."""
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
    inject = lambda temp,level=0: page.evaluate(
        "([t,l])=>window.palmDevice('Test phone',t,1.25,l)", [temp,level])

    assert text("number") == "40" and text("battery") == "—"
    for w,h in [(340,670),(393,800),(412,890),(448,920)]:
        page.set_viewport_size(dict(width=w,height=h))
        assert page.evaluate("document.body.scrollWidth <= innerWidth && document.body.scrollHeight <= innerHeight")
        if w == 393:
            page.screenshot(path=str(output / "preview.png"))
    page.set_viewport_size(dict(width=393,height=800))
    click("info")
    assert item("about").is_visible()
    click("understood")
    xy=item("scale").bounding_box()
    page.touchscreen.tap(xy["x"]+xy["width"]/2, xy["y"]+xy["height"]*0.06)
    assert text("number") == "41"
    for _ in range(12):
        click("plus")
    assert text("number") == "50" and item("plus").is_disabled()
    for _ in range(22):
        click("minus")
    assert text("number") == "32" and item("minus").is_disabled()
    click("custom")
    for value in [0,61,1.5,60]:
        item("amount").evaluate("(el,n)=>el.value=n",value)
        click("confirm")
        assert item("picker").is_visible() == (value != 60)
    assert text("duration") == "60 分钟"
    page.reload()
    assert text("duration") == "60 分钟" and text("number") == "32"
    page.locator('[data-min="1"]').evaluate("el=>el.click()")
    for _ in range(18):
        click("plus")
    click("start")
    assert text("remaining") == "01:00" and text("number") == "26.0"
    assert item("monitor").is_disabled() and item("minutes").is_hidden()
    page.clock.run_for(10030)
    assert text("remaining") == "00:50" and 26 < float(text("number")) < 50
    page.evaluate("window.palmSuspend()")
    page.clock.run_for(7000)
    assert text("remaining") == "00:50" and text("action") == "继续模拟"
    click("start")
    page.clock.run_for(15000)
    assert text("number") == "50.0" and text("remaining") == "00:35"
    page.screenshot(path=str(output / "simulation.png"))
    page.clock.run_for(35050)
    assert "模拟已完成" in text("report") and text("action") == "开始模拟"
    click("start")
    click("stop")
    assert text("report") == "已结束模拟"
    click("monitor")
    assert item("start").is_disabled()
    inject(312)
    assert text("battery") == "31.2 °C" and text("cpu") == "1.3 %"
    click("start")
    inject(379)
    assert text("number") == "37.9" and text("action") == "暂停"
    inject(380)
    assert "已达到提醒值" in text("report") and "最高 38.0°C" in text("report")
    click("start")
    assert text("action") == "开始监测"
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
    assert "计时结束" in text("report")
    assert not errors, errors
    assert all(url.startswith("file:") for url in requests), requests
    print("PASS: layout, offline assets, dial, bounds, duration, persistence, simulated ramp, "
          "foreground pause, resume, deadlines, stop, missing sensor, threshold, thermal event")
    browser.close()
