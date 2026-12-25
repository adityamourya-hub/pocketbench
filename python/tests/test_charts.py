import re

from pocketbench import charts
from pocketbench.stats import Point, Spread


def test_numbers_of_similar_size_show_the_same_precision():
    assert [charts.number(v) for v in (12.0, 12.24, 95)] == ["12.0", "12.2", "95.0"]
    assert [charts.number(v) for v in (7.841, 1.4, 461.2, 11013)] == ["7.84", "1.40", "461", "11,013"]


def test_axis_values_are_not_padded_with_zeros():
    assert [charts.tick_label(v) for v in (0, 2.5, 10, 0.5, 1000)] == ["0", "2.5", "10", "0.5", "1,000"]


def test_a_tight_cluster_is_spread_out_but_not_blown_up():
    low, high = charts.window([12.0, 12.1, 12.2])
    assert low <= 12.0 and high >= 12.2
    assert high - low > 0.19 * 12.1, "a 2% spread must not fill the whole chart"
    assert high - low < 6


def test_two_charts_can_share_one_time_axis():
    a = charts.line("a", "u", [Point(0, 1), Point(560, 1)], end=600)
    b = charts.line("b", "u", [Point(0, 1), Point(600, 1)], end=600)

    def minutes(svg):
        return re.findall(r'text-anchor="middle"[^>]*>([\d.]+)<', svg)

    assert minutes(a) == minutes(b)


def test_dots_stay_inside_the_chart():
    svg = charts.ranges("t", "tokens/s", [("a", Spread((9.0, 14.0))), ("b", Spread((11.0,)))])
    for x in re.findall(r'cx="([\d.]+)"', svg):
        assert 0 < float(x) < charts.WIDTH
