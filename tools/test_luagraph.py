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

    def test_multiple_assignment(self):
        f = luagraph.facts('A, B.c, D[1] = 1, 2, 3\nlocal e\ne, G = 1, 2\nif x == y then end')
        self.assertEqual(f['writes'], {'A', 'B', 'D', 'G'})
        self.assertNotIn('A', f['reads'])
        self.assertIn('x', f['reads'])
        h = luagraph.facts('local x\nY = 1')
        self.assertEqual(h['writes'], {'Y'})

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


class Layout:
    """A temp tree: workshop/<id>/mods/<name>/42/media/lua/... and vanilla/..."""

    def __init__(self):
        self.root = tempfile.mkdtemp()
        self.workshop = os.path.join(self.root, 'workshop')
        self.vanilla = os.path.join(self.root, 'vanilla')
        os.makedirs(self.workshop)
        os.makedirs(self.vanilla)
        self.vanilla_file('client/vanilla.lua', 'Vanilla = 1')
        self.credits = os.path.join(self.root, 'CREDITS.md')

    def mod(self, ident, files, workshop=True):
        """files: {'client/a.lua': 'text'}. Returns the mod's media/lua folder."""
        base = os.path.join(self.workshop, ident) if workshop else os.path.join(self.root, 'local', ident)
        lua = os.path.join(base, '42', 'media', 'lua')
        for path, text in files.items():
            full = os.path.join(lua, path)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, 'w') as f:
                f.write(text)
        return lua

    def vanilla_file(self, path, text):
        full = os.path.join(self.vanilla, 'media', 'lua', path)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, 'w') as f:
            f.write(text)

    def mods_file(self, ids):
        p = os.path.join(self.root, 'active.txt')
        with open(p, 'w') as f:
            f.write('VERSION = 1,\n\nmods\n{\n')
            for i in ids:
                f.write('    mod = %s,\n' % i)
            f.write('}\n')
        return p

    def write(self, name, text):
        p = os.path.join(self.root, name)
        with open(p, 'w') as f:
            f.write(text)
        return p

    def scan(self, ids, costs=None, credits=True):
        args = ['--mods', self.mods_file(ids), '--workshop', self.workshop,
                '--local', os.path.join(self.root, 'local'), '--vanilla', self.vanilla]
        if credits:
            args += ['--credits', self.credits]
        if costs:
            args += ['--costs', costs]
        return luagraph.run(args)[0]

    def close(self):
        shutil.rmtree(self.root, ignore_errors=True)


class GraphTest(unittest.TestCase):
    def setUp(self):
        self.lay = Layout()
        self.addCleanup(self.lay.close)

    def test_read_edge(self):
        self.lay.mod('A', {'client/a.lua': 'Foo = 1'})
        self.lay.mod('B', {'client/b.lua': 'print(Foo)'})
        r = self.lay.scan(['A', 'B'])
        self.assertEqual(len(r['clusters']), 1)
        self.assertEqual(r['clusters'][0]['mods'], ['A', 'B'])

    def test_independent_mods(self):
        self.lay.mod('A', {'client/a.lua': 'OnlyA = 1\nprint(OnlyA)'})
        self.lay.mod('B', {'client/b.lua': 'OnlyB = 1\nprint(OnlyB)'})
        r = self.lay.scan(['A', 'B'])
        self.assertEqual(len(r['clusters']), 2)
        self.assertEqual(r['cross_edges'], 0)

    def test_vanilla_names_do_not_merge(self):
        self.lay.mod('A', {'client/a.lua': 'local p = ISPanel:derive("X")'})
        self.lay.mod('B', {'client/b.lua': 'local q = ISPanel:derive("Y")'})
        self.lay.vanilla_file('shared/ISPanel.lua', 'ISPanel = {}\nfunction ISPanel:derive(n) end')
        r = self.lay.scan(['A', 'B'])
        self.assertEqual(len(r['clusters']), 2)
        self.assertEqual(r['vanilla_reads']['A'], 1)
        self.assertEqual(r['vanilla_reads']['B'], 1)

    def test_shared_write(self):
        self.lay.mod('A', {'client/a.lua': 'Config = {a = 1}'})
        self.lay.mod('B', {'client/b.lua': 'Config = {b = 2}'})
        r = self.lay.scan(['A', 'B'])
        self.assertEqual(len(r['clusters']), 1)
        self.assertIn('Config', r['shared_writes'])
        self.assertEqual(sorted(r['shared_writes']['Config']), ['A', 'B'])

    def test_require_edge(self):
        self.lay.mod('A', {'client/a.lua': 'require "BStuff/util"'})
        self.lay.mod('B', {'client/BStuff/util.lua': 'return {}'})
        r = self.lay.scan(['A', 'B'])
        self.assertEqual(len(r['clusters']), 1)

    def test_unparsed_listed(self):
        self.lay.mod('A', {'client/a.lua': 'Bad = 1', 'client/b.lua': 'x = [[ unterminated'})
        r = self.lay.scan(['A'])
        self.assertEqual(r['unparsed'], 1)
        self.assertIn('Bad', r['mod_writes']['A'])

    def test_credits_skipped(self):
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1'})
        self.lay.mod('999999999', {'client/x.lua': 'Foo = 1'})
        with open(self.lay.credits, 'w') as f:
            f.write('| 999999999 | Some Mod | credited |\n')
        r = self.lay.scan(['A', '999999999'])
        self.assertEqual(r['skipped'], 1)
        self.assertEqual(r['mods'], 1)

    def test_credits_skipped_by_workshop_folder(self):
        # default.txt lists mod names, CREDITS.md numeric ids: the skip must go through the folder
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1'})
        self.lay.mod('222222222', {'client/x.lua': 'Foo = 1'})
        # a local mod listed by name, credited under another item id
        self.lay.mod('Amber', {'client/y.lua': 'Bar = 1'}, workshop=False)
        os.symlink(os.path.join(self.lay.workshop, '222222222'),
                   os.path.join(self.lay.root, 'local', '222222222'), target_is_directory=True)
        with open(self.lay.credits, 'w') as f:
            f.write('| 222222222 | Some Mod | credited |\n')
        r = self.lay.scan(['A', '222222222'])
        self.assertEqual(r['skipped'], 1)
        self.assertEqual(r['mods'], 1)

    def test_missing_mods_counted(self):
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1'})
        r = self.lay.scan(['A', 'NoSuchMod'])
        self.assertEqual(r['missing'], ['NoSuchMod'])

    def test_version_folder_resolves_to_mod_root(self):
        # a mod.info in 42.20/ while the Lua is in common/media/lua
        base = os.path.join(self.lay.workshop, '333333333', 'mods', 'Versioned')
        os.makedirs(os.path.join(base, '42.20'))
        with open(os.path.join(base, '42.20', 'mod.info'), 'w') as f:
            f.write('id=Versioned\n')
        lua = os.path.join(base, 'common', 'media', 'lua', 'client')
        os.makedirs(lua)
        with open(os.path.join(lua, 'v.lua'), 'w') as f:
            f.write('VersionedOnly = 1\n')
        r = self.lay.scan(['Versioned'])
        self.assertEqual(r['mod_writes']['Versioned'], ['VersionedOnly'])

    def test_cross_edges_are_between_final_clusters(self):
        # two mods that share nothing must not be joined, and the count must be a measurement
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1'})
        self.lay.mod('B', {'client/b.lua': 'BOnly = 1'})
        r = self.lay.scan(['A', 'B'])
        self.assertEqual(r['cross_edges'], 0)
        self.assertEqual(len(r['clusters']), 2)

    def test_empty_vanilla_is_refused(self):
        # a --vanilla path with no media/lua would silently drop the vanilla separation
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1'})
        empty = os.path.join(self.lay.root, 'empty')
        os.makedirs(empty)
        with self.assertRaises(SystemExit):
            luagraph.run(['--mods', self.lay.mods_file(['A']), '--workshop', self.lay.workshop,
                          '--local', os.path.join(self.lay.root, 'local'), '--vanilla', empty])

    def test_missing_costs_file_is_not_a_drop(self):
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1'})
        self.lay.mod('B', {'client/b.lua': 'BOnly = 1'})
        r = self.lay.scan(['A', 'B'], costs=os.path.join(self.lay.root, 'nope.out'))
        self.assertEqual(r['verdict'], 'needs costs')

    def test_verdict_drop_single_cluster(self):
        for i in ('A', 'B', 'C', 'D', 'E'):
            prev = chr(ord(i) - 1) if i != 'A' else None
            text = 'G%s = 1\n' % i + ('print(G%s)\n' % prev if prev else '')
            self.lay.mod(i, {'client/%s.lua' % i.lower(): text})
        r = self.lay.scan(['A', 'B', 'C', 'D', 'E'])
        self.assertEqual(r['verdict'], 'drop')

    def test_verdict_needs_costs(self):
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1'})
        self.lay.mod('B', {'client/b.lua': 'BOnly = 1'})
        r = self.lay.scan(['A', 'B'])
        self.assertEqual(r['verdict'], 'needs costs')

    def test_costs_sum(self):
        self.lay.mod('A', {'client/a.lua': 'AOnly = 1\nprint(AOnly)'})
        self.lay.mod('B', {'client/b.lua': 'BOnly = 1\nprint(BOnly)'})
        costs = self.lay.write('lua.out', '# t\n[PZButter]lua:   4.000 ms/s  OnTick   10 calls  /x/mod-A/client/a.lua:1\n'
                                       '[PZButter]lua:   1.500 ms/s  OnTick    2 calls  /x/mod-B/client/b.lua:1\n')
        r = self.lay.scan(['A', 'B'], costs=costs)
        by_mods = {tuple(sorted(c['mods'])): c for c in r['clusters']}
        self.assertAlmostEqual(by_mods[('A',)]['ms_per_s'], 4.0)
        self.assertAlmostEqual(by_mods[('B',)]['ms_per_s'], 1.5)


if __name__ == '__main__':
    unittest.main()
