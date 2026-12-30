import assert from 'node:assert/strict'
import test from 'node:test'
import { isFacebookBrowser } from '../src/facebook-inline.js'

test('Facebook detection recognizes iOS web views without requiring a particular app version', () => {
  for (const ua of ['Mobile [FBAN/FBIOS;FBAV/500.0;]', 'Mobile [FBAN/FBIOS;]', 'Mobile [FB_IAB/FBIOS;]', 'Mobile [FBAV/500.0;]']) {
    assert.equal(isFacebookBrowser(ua), true)
  }
})

test('other iOS browsers keep their own startup path even with shared Meta identifiers', () => {
  for (const ua of ['Mobile Safari', 'CriOS/120', 'Instagram 300 [FBAV/300.0;]', 'Mobile [FBAN/MessengerForiOS;FBAV/502;]', '']) {
    assert.equal(isFacebookBrowser(ua), false)
  }
})
