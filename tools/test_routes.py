"""The S5 drive route is a loop on roads: a long leg off the axes cuts across the country (C-533: the car wedged in a forest)."""
import math
import pathlib
import unittest

ROUTES = pathlib.Path(__file__).with_name("routes.txt")


class RoadRoute(unittest.TestCase):
    def test_no_long_diagonal_leg(self):
        lines = [l for l in ROUTES.read_text().splitlines() if ":S5 devRoute=" in l]
        self.assertTrue(lines)
        for line in lines:
            route = [tuple(map(int, p.split(","))) for p in line.split("devRoute=")[1].split()[0].split(";")]
            for (ax, ay), (bx, by) in zip(route, route[1:] + route[:1]):   # the last leg closes the loop
                off_axis = math.degrees(math.atan2(min(abs(bx - ax), abs(by - ay)), max(abs(bx - ax), abs(by - ay))))
                with self.subTest(save=line.split()[0], leg=f"{ax},{ay} -> {bx},{by}"):
                    self.assertFalse(math.hypot(bx - ax, by - ay) > 60 and off_axis > 5)


if __name__ == "__main__":
    unittest.main()
