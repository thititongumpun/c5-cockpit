// Offline map look (plan 009): a "Google Maps night"-like style for protomaps-leaflet 5.1.0 instead of its stock dark flavour (too low contrast).
// vecStyle(dark) -> {paint, label, bg} for layer.paintRules / labelRules / backgroundColor. Day = same road/label structure in light colours.
var VEC_PAL = {
  night: {bg:'#1b2431', land:'#232f40', water:'#0e1626', park:'#1d3b30', bld:'#2d3a4e', minor:'#66768c', major:'#b39b43', hwy:'#c0702a',
          cMinor:'#0f151e', cMajor:'#0f151e', cHwy:'#2a170a', rail:'#4a5a70', text:'#f5f7fa', halo:'#0b1220', sea:'#8fb0dc'},
  day:   {bg:'#e8eaed', land:'#f2f0eb', water:'#a9c9ea', park:'#c5e3b8', bld:'#e1ded6', minor:'#ffffff', major:'#fde293', hwy:'#f6a35a',
          cMinor:'#cdd1d6', cMajor:'#d9b957', cHwy:'#c97a2a', rail:'#b9bfc7', text:'#1c2530', halo:'#ffffff', sea:'#4a6fa5'}
};
var VEC_PARKS = ['national_park', 'park', 'cemetery', 'protected_area', 'nature_reserve', 'forest', 'golf_course', 'allotments', 'village_green', 'playground', 'zoo'];

function vecStyle(dark) {
  var P = protomapsL, c = VEC_PAL[dark ? 'night' : 'day'];
  function lerp(st) { // [[zoom, px], …] -> piecewise linear width, clamped at both ends
    return function (z) {
      if (z <= st[0][0]) return st[0][1];
      for (var i = 1; i < st.length; i++) if (z <= st[i][0]) return st[i - 1][1] + (st[i][1] - st[i - 1][1]) * (z - st[i - 1][0]) / (st[i][0] - st[i - 1][0]);
      return st[st.length - 1][1];
    };
  }
  function kinds(ks) { return function (z, f) { return ks.indexOf(f.props.kind) >= 0; }; }
  function road(color, w, ks, grow) { // grow = extra px on both sides: > 0 makes the casing under the same road
    var wf = lerp(w);
    return {dataLayer: 'roads', filter: kinds(ks), symbolizer: new P.LineSymbolizer({color: color, width: function (z) { var v = wf(z); return v > 0 ? v + (grow || 0) : 0; }})};
  }
  var minorW = [[13, 0], [14, 1], [16, 3], [17, 5.5], [19, 14]], majorW = [[8, 0], [10, 0.8], [13, 2.2], [15, 4.5], [17, 10], [18, 11], [19, 14]],
      hwyW = [[6, 0.8], [11, 2.2], [13, 3.4], [15, 7], [17, 14], [18, 14], [19, 18]], otherW = [[15.5, 0], [16, 1.6], [19, 6]];
  var paint = [
    {dataLayer: 'earth', symbolizer: new P.PolygonSymbolizer({fill: c.land})},
    {dataLayer: 'landuse', filter: kinds(VEC_PARKS), symbolizer: new P.PolygonSymbolizer({fill: c.park})},
    {dataLayer: 'water', filter: function (z, f) { return f.geomType === P.GeomType.Polygon; }, symbolizer: new P.PolygonSymbolizer({fill: c.water})},
    {dataLayer: 'water', minzoom: 14, filter: function (z, f) { return f.geomType === P.GeomType.Line && (f.props.kind === 'river' || f.props.kind === 'stream'); },
      symbolizer: new P.LineSymbolizer({color: c.water, width: lerp([[9, 0], [10, 1], [18, 12]])})},
    {dataLayer: 'buildings', symbolizer: new P.PolygonSymbolizer({fill: c.bld, opacity: 0.85})},
    {dataLayer: 'roads', filter: kinds(['rail']), symbolizer: new P.LineSymbolizer({color: c.rail, width: lerp([[12, 0], [14, 1], [18, 2]])})},
    // casings first, then the fills from minor to highway, so a highway crosses over a side road
    road(c.cMinor, minorW, ['minor_road'], 2.4), road(c.cMajor, majorW, ['major_road'], 1.6), road(c.cHwy, hwyW, ['highway'], 2),
    road(c.minor, otherW, ['other']), road(c.minor, minorW, ['minor_road']), road(c.major, majorW, ['major_road']), road(c.hwy, hwyW, ['highway'])
  ];
  // places, water names and the like keep protomaps' rules, recoloured; road names are ours (sizes below)
  var flavor = {city_label: c.text, city_label_halo: c.halo, state_label: c.text, state_label_halo: c.halo, country_label: c.text, ocean_label: c.sea,
    roads_label_major: c.text, roads_label_major_halo: c.halo, roads_label_minor: c.text, roads_label_minor_halo: c.halo};
  var label = P.labelRules(flavor, 'th').filter(function (r) { return r.dataLayer !== 'roads'; });
  var names = ['name:th', 'name'];
  label.push(
    {dataLayer: 'roads', minzoom: 13, filter: kinds(['highway', 'major_road']),
      symbolizer: new P.LineLabelSymbolizer({labelProps: names, fill: c.text, stroke: c.halo, width: 3, font: '600 16px sans-serif'})},
    {dataLayer: 'roads', minzoom: 16, filter: kinds(['minor_road']),
      symbolizer: new P.LineLabelSymbolizer({labelProps: names, fill: c.text, stroke: c.halo, width: 3, font: '500 13px sans-serif'})});
  // no POI label rules at all (the stock style has none either): nothing to hide below z17
  return {paint: paint, label: label, bg: c.bg};
}

// plan 107 junction picture: the same tiles drawn plain, like a road diagram: ground, water and roads near their real width, no names.
// Colours are shared with map.html (.jv-road) and the Worker's Google Static style, so the drawn lanes blend into the map's roads.
var VEC_JV = {night: {bg:'#10171e', water:'#0b1320', road:'#3d4a59'}, day: {bg:'#e8ecef', water:'#a9cdf0', road:'#2b323a'}};
function vecJunctionStyle(dark) {
  var P = protomapsL, c = VEC_JV[dark ? 'night' : 'day'];
  function w(at18) { return function (z) { return Math.max(4, at18 * Math.pow(2, z - 18)); }; } // px at z18 (0.58 m/px in Thailand), doubling per level; 4 px floor: a soi stays visible at z16
  function road(ks, at18) { return {dataLayer: 'roads', filter: function (z, f) { return ks.indexOf(f.props.kind) >= 0; }, symbolizer: new P.LineSymbolizer({color: c.road, width: w(at18)})}; }
  return {bg: c.bg, label: [], paint: [
    {dataLayer: 'earth', symbolizer: new P.PolygonSymbolizer({fill: c.bg})},
    {dataLayer: 'water', filter: function (z, f) { return f.geomType === P.GeomType.Polygon; }, symbolizer: new P.PolygonSymbolizer({fill: c.water})},
    road(['minor_road'], 10), road(['major_road'], 18), road(['highway'], 22)]}; // about 6 m, 10 m and 13 m of carriageway
}
