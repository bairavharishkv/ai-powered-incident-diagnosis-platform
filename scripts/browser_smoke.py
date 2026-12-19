"""Optional real browser check against a running local Pulse stack.

Install playwright and its Chromium: python -m pip install playwright
python -m playwright install chromium
"""
from client import settings
import os
from playwright.sync_api import sync_playwright, expect

base=os.getenv("PULSE_URL","http://localhost:8091")
env=settings()
with sync_playwright() as p:
    browser=p.chromium.launch(headless=True)
    page=browser.new_page(viewport={"width":1440,"height":1000})
    errors=[]
    page.on("pageerror",lambda error:errors.append(str(error)))
    page.goto(base)
    page.select_option("#username","alpha-operator")
    page.fill("#password",env["OPERATOR_PASSWORD"])
    page.click("#login-form button")
    expect(page.locator("#workspace")).to_be_visible(timeout=15000)
    page.click("#new-button")
    expect(page.locator("#incident-form")).to_be_visible()
    page.select_option("#template","pool")
    external=page.input_value("#external")
    page.click("#submit-incident")
    expect(page.locator("#incident-external")).to_have_text(external,timeout=20000)
    expect(page.locator("#incident-state")).to_have_text("Awaiting approval",timeout=30000)
    expect(page.locator("#hypotheses")).to_contain_text("Database connection pool exhaustion")
    expect(page.locator("#evidence")).to_contain_text("ALPHA-2025-041")
    expect(page.locator("#review-note")).to_contain_text("A reviewer must")
    page.click("#logout")
    page.select_option("#username","alpha-reviewer")
    page.fill("#password",env["REVIEWER_PASSWORD"])
    page.click("#login-form button")
    expect(page.locator("#incident-external")).to_have_text(external,timeout=15000)
    expect(page.locator("#review-form")).to_be_visible()
    page.fill("#review-reason","Synthetic browser review, no planned execution.")
    page.click("#approve")
    expect(page.locator("#incident-state")).to_have_text("Approved",timeout=15000)
    expect(page.locator("#decision")).to_contain_text("NOT EXECUTED")
    expect(page.locator("#timeline")).to_contain_text("Remediation approved")
    assert not errors,errors
    browser.close()
print("Browser smoke passed: login, ingest, evidence, role gating, approve, audit, and no execution.")
