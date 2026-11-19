#!/usr/bin/env python3
"""Tests for tools/luagraph.py: the per-file facts and the mod graph."""

import os
import shutil
import tempfile
import unittest

import luagraph


class TokenTest(unittest.TestCase):
    def test_tokens_basic(self):
        toks = luagraph.tokens('local x = "a--b" -- c')
        strings = [t for t in toks if t[0] == 'string']
        self.assertEqual([t[1] for t in strings], ['a--b'])
        self.assertEqual([t[1] for t in toks if t[0] == 'name'], ['x'])

    def test_long_brackets(self):
        f = luagraph.facts('--[==[ x = 1 ]==] y = [[ z = 2 ]]')
        self.assertEqual(f['writes'], {'y'})

    def test_strings_and_comments(self):
        f = luagraph.facts('-- Foo = 1\ns = "Bar = 2"')
        self.assertEqual(f['writes'], {'s'})


class FactTest(unittest.TestCase):
    def test_global_forms(self):
        f = luagraph.facts('A = 1\nB.c = 2\nfunction D.e() end\nfunction F:g() end\nfunction H() end')
        self.assertEqual(f['writes'], {'A', 'B', 'D', 'F', 'H'})

    def test_local_shadowing(self):
        f = luagraph.facts('local Events = {} ; Events.OnTick.Add(f)')
        self.assertEqual(f['events'], set())
        self.assertNotIn('Events', f['reads'])
        g = luagraph.facts('function f(getPlayer) getPlayer() end')
        self.assertNotIn('getPlayer', g['reads'])

    def test_block_scope(self):
        f = luagraph.facts('do local q = 1 end q = 2')
        self.assertEqual(f['writes'], {'q'})

    def test_events_and_requires(self):
        f = luagraph.facts('Events.OnTick.Add(x)\nrequire "ISUI/ISPanel"')
        self.assertEqual(f['events'], {'OnTick'})
        self.assertEqual(f['requires'], ['ISUI/ISPanel'])

    def test_calls(self):
        f = luagraph.facts('getPlayer():getSquare()')
        self.assertIn('getPlayer', f['calls'])
        self.assertNotIn('getSquare', f['reads'])


if __name__ == '__main__':
    unittest.main()
