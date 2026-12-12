// SPDX-License-Identifier: AGPL-3.0-only

#include "motion_flow.h"

#include <android/log.h>
#include <sys/system_properties.h>

#include <initializer_list>
#include <string>
#include <vector>

#define LOG_TAG "FarsofaSmooth"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// What the shaders below are built with: put in after the first line of each. Every one of these was
// settled by measuring on pairs saved in play and on made-up pairs with a known answer; change them
// only after measuring again.
//
// PICK4 (each pixel of the picture in between choosing one of the motions around it) is off.
// On fine texture with the camera turning fast (gravel, sand) neighbouring pixels each
// chose a different motion and the picture came out peppered with bright dots: three times the
// isolated dots of the real pictures, against 1.35 times without it, for at most 0.9 dB inside the
// character and nothing around it. Judging over a patch and asking for a good fit (PICK_WIDE,
// PICK_FIT) removes the dots and the gain together. To try again: PICK4 0.02, PICK_REACH 0 or 1.
const char *const SETTINGS = R"(
#define CHROMA 2.0
#define MEAN_NEW
#define GEOM 12.0
#define SIDE_EDGES 24.0
#define ALIKE_BOTH 0.1
#define STILL_Q 0.0
#define SOFT_SIDES
)";

const char *const VERTEX = R"(#version 300 es
out vec2 vUv;
void main()
{
	vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
	vUv = corner;
	gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
}
)";

// The full picture to brightness at a quarter of the size: four samples, each the mean of four pixels.
const char *const SHRINK_FIRST = R"(#version 300 es
precision highp float;
uniform sampler2D uSource;
uniform vec2 uPixel;
in vec2 vUv;
out vec4 color;
void main()
{
	vec3 sum = vec3(0.0);
	for(int j = 0; j < 2; j++)
		for(int i = 0; i < 2; i++)
			sum += sqrt(texture(uSource, vUv + (vec2(float(i), float(j)) - 0.5) * 2.0 * uPixel).rgb);
	sum /= 4.0;
	// Brightness in red; in green and blue, how far blue and red stand from it. Skin against a wall
	// of much the same brightness still differs there.
	float y = dot(sum, vec3(0.299, 0.587, 0.114));
	color = vec4(y, 0.5 + 0.5 * (sum.b - y), 0.5 + 0.5 * (sum.r - y), 1.0);
}
)";

const char *const SHRINK = R"(#version 300 es
precision highp float;
uniform sampler2D uSource;
in vec2 vUv;
out vec4 color;
void main()
{
	color = vec4(texture(uSource, vUv).rgb, 1.0);
}
)";

// For each spot of the newer picture: where it was in the older one. Starts from the answer found
// on the smaller picture and tries the places around it, keeping the one where a small patch
// matches best. The motion is kept as a fraction of the picture, so every size speaks the same unit.
const char *const MATCH_COMMON = R"(#version 300 es
precision highp float;
uniform sampler2D uOlder;
uniform sampler2D uNewer;
uniform vec2 uTexel;
uniform float uTaps;
in vec2 vUv;
out vec4 color;
float newer[9];
vec3 newerAll[9];
void readNewer()
{
	for(int j = 0; j < 3; j++)
		for(int i = 0; i < 3; i++)
		{
			newerAll[j * 3 + i] = texture(uNewer, vUv + vec2(float(i - 1), float(j - 1)) * uTexel * uTaps).rgb;
			newer[j * 3 + i] = newerAll[j * 3 + i].r;
		}
}
float costOf(vec2 motion)
{
	float cost = 0.0;
	for(int j = 0; j < 3; j++)
		for(int i = 0; i < 3; i++)
		{
			vec3 d = abs(newerAll[j * 3 + i] - texture(uOlder, vUv + vec2(float(i - 1), float(j - 1)) * uTexel * uTaps - motion).rgb);
#ifdef CHROMA
			cost += d.r + CHROMA * (d.g + d.b);
#else
			cost += d.r;
#endif
		}
	return cost;
}
)";

const char *const MATCH_BODY = R"(
uniform sampler2D uPrevious;
uniform float uStep;
uniform int uRadius;
uniform float uHasPrevious;
uniform float uBias;
uniform float uFinest;
uniform sampler2D uWholeTex;
void main()
{
	readNewer();
	vec2 start = uHasPrevious > 0.5 ? texture(uPrevious, vUv).rg : vec2(0.0);
#ifdef PICK_PARENT
	// The answer of the smaller picture is taken from one of the four spots above this one, whichever
	// fits best here, not from a mix of the four: at the edge between a character standing still and
	// scenery sweeping by, a mix is a motion that belongs to neither, a strip of it as wide as the
	// spots are, and that strip was a good part of the smear around the character. (As the optical
	// flow of AMD's FidelityFX does it.)
	if(uHasPrevious > 0.5)
	{
		ivec2 size = textureSize(uPrevious, 0);
		ivec2 base = ivec2(floor(vUv * vec2(size) - 0.5));
		float fit = 1.0e9;
		for(int j = 0; j < 2; j++)
			for(int i = 0; i < 2; i++)
			{
				vec2 c = texelFetch(uPrevious, clamp(base + ivec2(i, j), ivec2(0), size - 1), 0).rg;
				float cost = costOf(c);
				if(cost < fit)
				{
					fit = cost;
					start = c;
				}
			}
	}
#endif
	float best = 1.0e9;
	vec2 found = start;
	for(int dy = -uRadius; dy <= uRadius; dy++)
		for(int dx = -uRadius; dx <= uRadius; dx++)
		{
			vec2 shift = vec2(float(dx), float(dy));
			vec2 candidate = start + shift * uStep * uTexel;
			// Between near equals, the one that changes the least: a patch of sky or road fits
			// almost anywhere, and left to itself picks a different anywhere each time.
			float cost = costOf(candidate) + uBias * length(shift);
			if(cost < best)
			{
				best = cost;
				found = candidate;
			}
		}
	// What stays put on the screen while everything behind it sweeps by: the player's character,
	// when the camera turns around them. The coarser levels gave that spot the background's motion,
	// too far off for this search to get back from, and the trees behind were drawn over the head.
	// Standing still is always tried.
	if(uHasPrevious > 0.5)
	{
		float cost = costOf(vec2(0.0)) + uBias;
#ifdef ZERO_LE
		// At the last step, standing still wins whenever it fits at least as well as the best found.
		if(uFinest > 0.5)
			cost -= uBias + ZERO_LE;
#endif
		if(cost < best)
		{
			best = cost;
			found = vec2(0.0);
		}
#ifdef WHOLE_CAND
		// And the motion of the picture as a whole, the camera's, is always tried too.
		vec2 whole = texelFetch(uWholeTex, ivec2(0), 0).rg;
		cost = costOf(whole) + WHOLE_CAND;
		if(cost < best)
		{
			best = cost;
			found = whole;
		}
#endif
	}
	// How much there is here to tell motion by: nothing, on a flat patch.
	float contrast = 0.0;
	for(int i = 0; i < 9; i++)
		contrast += abs(newer[i] - newer[4]);
	color = vec4(found, best, smoothstep(0.004, 0.02, contrast / 8.0));
}
)";

// The motion of the picture as a whole, read off the smallest picture: the average of what was found
// there, then again leaving out what moves unlike that average (the character, standing still while
// the camera turns). One point. The search at every larger size tries it at every spot, so that
// scenery which the search lost (it came out from behind something) still has the camera's motion
// to fall back on. (MVTools and win-fg both carry the camera's motion down the sizes like this.)
const char *const WHOLE_SEARCH = R"(#version 300 es
precision highp float;
uniform sampler2D uFlow;
uniform ivec2 uFrom;
in vec2 vUv;
out vec4 color;
void main()
{
	vec3 sum = vec3(0.0);
	for(int j = 0; j < uFrom.y; j++)
		for(int i = 0; i < uFrom.x; i++)
		{
			vec4 spot = texelFetch(uFlow, ivec2(i, j), 0);
			sum += vec3(spot.rg * spot.a, spot.a);
		}
	vec2 rough = sum.rg / max(sum.b, 0.0001);
	sum = vec3(0.0);
	for(int j = 0; j < uFrom.y; j++)
		for(int i = 0; i < uFrom.x; i++)
		{
			vec4 spot = texelFetch(uFlow, ivec2(i, j), 0);
			float counted = spot.a * (length(spot.rg - rough) < 0.03 ? 1.0 : 0.0);
			sum += vec3(spot.rg * counted, counted);
		}
	color = vec4(sum.b > 0.0 ? sum.rg / sum.b : rough, 0.0, 1.0);
}
)";

// Each spot may take the motion found three spots away on any side, if it fits clearly better:
// a right answer spreads into the wrong ones next to it.
const char *const SPREAD_BODY = R"(
uniform sampler2D uFlow;
uniform float uBias;
void main()
{
	readNewer();
	vec4 own = texture(uFlow, vUv);
	float best = costOf(own.rg);
	vec2 found = own.rg;
	for(int j = -1; j <= 1; j++)
		for(int i = -1; i <= 1; i++)
		{
			if(i == 0 && j == 0)
				continue;
			vec2 candidate = texture(uFlow, vUv + vec2(float(i), float(j)) * 3.0 * uTexel).rg;
			float cost = costOf(candidate) + uBias;
			if(cost < best)
			{
				best = cost;
				found = candidate;
			}
		}
	color = vec4(found, best, own.a);
}
)";

// Spots with nothing to tell motion by take it from the ones around that have.
const char *const FILL = R"(#version 300 es
precision highp float;
uniform sampler2D uFlow;
uniform vec2 uTexel;
in vec2 vUv;
out vec4 color;
void main()
{
	vec4 own = texture(uFlow, vUv);
	vec2 sum = vec2(0.0);
	float weight = 0.0;
	for(int j = -1; j <= 1; j++)
		for(int i = -1; i <= 1; i++)
		{
			vec4 beside = texture(uFlow, vUv + vec2(float(i), float(j)) * uTexel);
			sum += beside.rg * beside.a;
			weight += beside.a;
		}
	weight /= 9.0;
	sum /= 9.0;
	float keep = weight > 0.001 ? own.a : 1.0;
	color = vec4(mix(sum / max(weight, 0.0001), own.rg, keep), own.b, max(own.a, min(weight * 0.9, 1.0)));
}
)";

// Tidies the motion found: each spot takes the middle value of the nine around it. Unlike an average
// this throws away wrong answers without inventing, at the edge between two things that move
// differently, a motion that belongs to neither.
const char *const MEDIAN = R"(#version 300 es
precision highp float;
uniform sampler2D uFlow;
uniform vec2 uTexel;
in vec2 vUv;
out vec4 color;
#define s2(a, b) t = a; a = min(t, b); b = max(t, b);
#define mn3(a, b, c) s2(a, b); s2(a, c);
#define mx3(a, b, c) s2(b, c); s2(a, c);
#define mnmx3(a, b, c) mx3(a, b, c); s2(a, b);
#define mnmx4(a, b, c, d) s2(a, b); s2(c, d); s2(a, c); s2(b, d);
#define mnmx5(a, b, c, d, e) s2(a, b); s2(c, d); mn3(a, c, e); mx3(b, d, e);
#define mnmx6(a, b, c, d, e, f) s2(a, d); s2(b, e); s2(c, f); mn3(a, b, c); mx3(d, e, f);
void main()
{
	vec2 v[9];
	for(int j = 0; j < 3; j++)
		for(int i = 0; i < 3; i++)
			v[j * 3 + i] = texture(uFlow, vUv + vec2(float(i - 1), float(j - 1)) * uTexel).rg;
	vec4 own = texture(uFlow, vUv);
#ifdef VECTOR_MEDIAN
	// Of the nine motions, the one nearest to all the others: always one that was really found.
	// Taking the middle of the sideways parts and the middle of the up-and-down parts separately can
	// pair them into a motion nothing has.
	float least = 1.0e9;
	vec2 middle = v[4];
	for(int i = 0; i < 9; i++)
	{
		float sum = 0.0;
		for(int j = 0; j < 9; j++)
			sum += length(v[i] - v[j]);
		if(sum < least)
		{
			least = sum;
			middle = v[i];
		}
	}
	color = vec4(middle, own.b, own.a);
#else
	vec2 t;
	mnmx6(v[0], v[1], v[2], v[3], v[4], v[5]);
	mnmx5(v[1], v[2], v[3], v[4], v[6]);
	mnmx4(v[2], v[3], v[4], v[7]);
	mnmx3(v[3], v[4], v[8]);
	color = vec4(v[4], own.b, own.a);
#endif
}
)";

// How well the motion fits, and how well no motion at all would, shrunk to a handful of numbers
// that can be read back.
const char *const COST_BODY = R"(
uniform sampler2D uFlow;
void main()
{
	readNewer();
	color = vec4(clamp(texture(uFlow, vUv).b * 0.5, 0.0, 1.0), clamp(costOf(vec2(0.0)) * 0.5, 0.0, 1.0),
			clamp(0.5 + newer[4] - texture(uOlder, vUv).r, 0.0, 1.0), 1.0);
}
)";

// The picture itself, moved along the motion. In between two frames, each is carried towards the
// moment wanted and the two are mixed.
//
// The motion is known for each spot of the newer frame. At the moment in between, what was at a
// spot has only come part of the way, so the motion to use there is that of the spot it is heading
// for; found by stepping towards it a couple of times. Without this everything that moves drags a
// ghost of itself along its edges, as wide as half its motion.
//
// Then each of the two frames is asked whether what it shows at its end of the motion is the same
// thing: where something came out from behind something else, one of them shows the thing in front,
// and only the other is used. What did not change between the two frames at all (the crosshair,
// the map, text) is left exactly where it is.
const char *const WARP = R"(#version 300 es
precision highp float;
uniform sampler2D uOlder;
uniform sampler2D uNewer;
uniform sampler2D uFlow;
uniform float uAmount;
uniform float uBetween;
uniform vec2 uSize;
in vec2 vUv;
out vec4 color;
float inside(vec2 p)
{
	return step(0.0, p.x) * step(p.x, 1.0) * step(0.0, p.y) * step(p.y, 1.0);
}
#ifdef PICK_WIDE
// How unlike the two ends of a motion are, over the pixel and four around it. Judged on the one
// pixel alone, neighbours on fine texture (gravel, sand, leaves) each chose a different motion
// whenever the camera turned fast, and the picture in between came out peppered with bright dots.
float pickCost(vec2 c)
{
	float cost = 0.0;
	for(int k = 0; k < 5; k++)
	{
		vec2 off = (k == 0 ? vec2(0.0) : k == 1 ? vec2(1.0, 1.0) : k == 2 ? vec2(-1.0, 1.0) : k == 3 ? vec2(1.0, -1.0) : vec2(-1.0, -1.0)) * PICK_WIDE / uSize;
		cost += distance(sqrt(texture(uOlder, vUv + off - uAmount * c).rgb), sqrt(texture(uNewer, vUv + off + (1.0 - uAmount) * c).rgb));
	}
	return cost / 5.0;
}
#endif
void main()
{
	vec3 stillOlder = texture(uOlder, vUv).rgb;
	vec3 stillNewer = texture(uNewer, vUv).rgb;
	// Compared as the eye sees them, not as light: otherwise dark scenes never count as different.
	float change = distance(sqrt(stillOlder), sqrt(stillNewer));
	// One spot looking the same in both frames proves nothing: in a moving picture two unrelated
	// things are the same colour there often enough (dark on dark, mostly), and keeping each such
	// spot as it was peppered the picture in between with dots. What really stays put on screen, a
	// crosshair or a line of text, is unchanged at its neighbours too: at least three of the spot and
	// the four around it have to agree.
	float unchanged = 1.0 - smoothstep(0.01, 0.04, change);
	float agreeing = unchanged;
	for(int i = 0; i < 4; i++)
	{
		vec2 off = (i == 0 ? vec2(2.0, 0.0) : i == 1 ? vec2(-2.0, 0.0) : i == 2 ? vec2(0.0, 2.0) : vec2(0.0, -2.0)) / uSize;
		agreeing += 1.0 - smoothstep(0.01, 0.04, distance(sqrt(texture(uOlder, vUv + off).rgb), sqrt(texture(uNewer, vUv + off).rgb)));
	}
	float settled = smoothstep(2.0, 3.0, agreeing);
	if(change < 0.01 && settled > 0.5)
	{
		color = vec4(stillNewer, 1.0);
		return;
	}
	vec3 result;
	if(uBetween > 0.5)
	{
		float ahead = 1.0 - uAmount;
		vec2 flow = texture(uFlow, vUv).rg;
		flow = texture(uFlow, vUv + ahead * flow).rg;
		flow = texture(uFlow, vUv + ahead * flow).rg;
		vec2 inNewer = vUv + ahead * flow;
		vec2 inOlder = vUv - uAmount * flow;
		vec3 a = texture(uOlder, inOlder).rgb;
		vec3 b = texture(uNewer, inNewer).rgb;
#ifdef PICK4
		// The motion is kept at a quarter of the picture's size, and read between its spots it is a
		// mix of them: along the outline of a character standing still in front of moving scenery,
		// a line a few pixels wide moved by neither's motion, flickering around them. Each pixel
		// there tries the four spots it sits between, unmixed, and keeps the one whose two ends
		// look most alike. (The selection AMD's optical flow uses going from one size to the next.)
		{
			ivec2 size = textureSize(uFlow, 0);
			ivec2 base = ivec2(floor(vUv * vec2(size) - 0.5));
#ifndef PICK_REACH
#define PICK_REACH 0
#endif
#ifdef PICK_WIDE
			float fit = pickCost(flow) - PICK4;
			vec2 chosen = flow;
			for(int j = -PICK_REACH; j < 2 + PICK_REACH; j++)
				for(int i = -PICK_REACH; i < 2 + PICK_REACH; i++)
				{
					vec2 c = texelFetch(uFlow, clamp(base + ivec2(i, j), ivec2(0), size - 1), 0).rg;
					float cost = pickCost(c);
					if(cost < fit)
					{
						fit = cost;
						chosen = c;
					}
				}
#ifndef PICK_FIT
#define PICK_FIT 1.0e9
#endif
			if(chosen != flow && fit < PICK_FIT)
			{
				flow = chosen;
				a = texture(uOlder, vUv - uAmount * flow).rgb;
				b = texture(uNewer, vUv + ahead * flow).rgb;
			}
#else
			float fit = distance(sqrt(a), sqrt(b)) - PICK4;
			for(int j = -PICK_REACH; j < 2 + PICK_REACH; j++)
				for(int i = -PICK_REACH; i < 2 + PICK_REACH; i++)
				{
					vec2 c = texelFetch(uFlow, clamp(base + ivec2(i, j), ivec2(0), size - 1), 0).rg;
					vec3 ca = texture(uOlder, vUv - uAmount * c).rgb;
					vec3 cb = texture(uNewer, vUv + ahead * c).rgb;
					float cost = distance(sqrt(ca), sqrt(cb));
					if(cost < fit)
					{
						fit = cost;
						flow = c;
						a = ca;
						b = cb;
					}
				}
#endif
			inNewer = vUv + ahead * flow;
			inOlder = vUv - uAmount * flow;
		}
#endif
		float offNewer = length((texture(uFlow, inNewer).rg - flow) * uSize);
		vec2 back = texture(uFlow, inOlder + flow).rg;
		back = texture(uFlow, inOlder + back).rg;
		float offOlder = length((back - flow) * uSize);
		float trustOlder = (1.0 - smoothstep(4.0, 14.0, offOlder)) * inside(inOlder);
		float trustNewer = (1.0 - smoothstep(4.0, 14.0, offNewer)) * inside(inNewer);
		// Something small that stays put on the screen (the crosshair, a marker) is too small for
		// the motion to know about, and what moves behind it would fetch it from where it sits in
		// each frame: one crosshair becomes three. So a sample is not believed when the spot it comes
		// from did not change between the frames, the other frame says something else, and it does
		// not look like what is here either.
		vec3 a2 = sqrt(a);
		vec3 b2 = sqrt(b);
		vec3 here = sqrt(0.5 * (stillOlder + stillNewer));
		float disagree = smoothstep(0.03, 0.10, distance(a2, b2));
		float fixedOlder = 1.0 - smoothstep(0.01, 0.04, distance(a2, sqrt(texture(uNewer, inOlder).rgb)));
		float fixedNewer = 1.0 - smoothstep(0.01, 0.04, distance(b2, sqrt(texture(uOlder, inNewer).rgb)));
		trustOlder *= 1.0 - fixedOlder * disagree * smoothstep(0.03, 0.10, distance(a2, here));
		trustNewer *= 1.0 - fixedNewer * disagree * smoothstep(0.03, 0.10, distance(b2, here));
		float weightOlder = (1.0 - uAmount) * trustOlder + 0.001;
		float weightNewer = uAmount * trustNewer + 0.001;
		result = (weightOlder * a + weightNewer * b) / (weightOlder + weightNewer);
	}
	else
	{
		// Ahead of the newer frame: what is seen here left from a spot further back, and it is that
		// spot's motion that says how far back.
		vec2 flow = texture(uFlow, vUv).rg;
		flow = texture(uFlow, vUv - uAmount * flow).rg;
		flow = texture(uFlow, vUv - uAmount * flow).rg;
		vec2 from = vUv - uAmount * flow;
		result = mix(stillNewer, texture(uNewer, from).rgb, inside(from));
	}
	float still = unchanged * settled;
	color = vec4(mix(result, stillNewer, still), 1.0);
}
)";

// ----------------------------------------------------------------------------------------------
// The careful way. What stands in front of moving scenery (the player's character, with the camera
// turning around them) has a strip of scenery beside it that only one of the two pictures shows:
// it was behind the character in the other. Motion found one way only has nothing to say there,
// and the strip came out smeared: the "aura". So the motion is found both ways, each spot is asked
// whether the two answers agree, and the spots where they do not take the motion of the scenery.
//
// Every stage here was worked out and measured first on pictures saved in play and on made-up
// pairs with a known answer.
// ----------------------------------------------------------------------------------------------

// uA is the brightness picture the motion starts from and uB the one it ends at; a field of motion
// lives on the grid of uB.
const char *const SHAPE_COMMON = R"(#version 300 es
precision highp float;
uniform sampler2D uA;
uniform sampler2D uB;
uniform sampler2D uFlow;
uniform vec2 uTexel;
uniform vec2 uSize;
in vec2 vUv;
out vec4 color;
float px(vec2 d)
{
	return length(d * uSize);
}
// How unlike the two ends of a motion are, [t] of the way along it: nine points around each end,
// each set with its own average taken off, so that a patch which only grew lighter or darker between
// the pictures (a face, as the light on it turns) still counts as the same patch. Compared plainly,
// such a patch lost to any dark, featureless thing behind it, and holes opened in it.
//
// shapeDetail is left holding how much there is to see at the two ends. A featureless patch is like
// any other featureless patch, by a small number; set against how little it holds, it is a poor fit.
float shapeDetail;
float shapeCost(vec2 c, float t)
{
	float a[9];
	float b[9];
	float meanA = 0.0;
	float meanB = 0.0;
	for(int j = 0; j < 3; j++)
		for(int i = 0; i < 3; i++)
		{
			vec2 o = vec2(float(i - 1), float(j - 1)) * uTexel;
			a[j * 3 + i] = texture(uA, vUv + o - t * c).r;
			b[j * 3 + i] = texture(uB, vUv + o + (1.0 - t) * c).r;
			meanA += a[j * 3 + i];
			meanB += b[j * 3 + i];
		}
	meanA /= 9.0;
	meanB /= 9.0;
	float cost = 0.0;
	shapeDetail = 0.0;
	for(int k = 0; k < 9; k++)
	{
		cost += abs((a[k] - meanA) - (b[k] - meanB));
		shapeDetail += 0.5 * (abs(a[k] - meanA) + abs(b[k] - meanB));
	}
#ifdef MEAN_NEW
	return cost + min(abs(meanA - meanB), 0.05);
#else
	return cost + 0.5 * min(abs(meanA - meanB), 0.08) * 9.0;
#endif
}
)";

// The wide patches of the search let what stands still spill a few spots past its own outline.
// Each spot tries the motion of spots a little way off, judged over a small patch.
const char *const SHARPEN_BODY = R"(
void main()
{
	vec4 own = texture(uFlow, vUv);
	float best = shapeCost(own.rg, 1.0) - 0.03;
	vec2 found = own.rg;
	for(int s = 0; s < 2; s++)
		for(int j = -1; j <= 1; j++)
			for(int i = -1; i <= 1; i++)
			{
				if(i == 0 && j == 0)
					continue;
				vec2 c = texture(uFlow, vUv + vec2(float(i), float(j)) * (s == 0 ? 3.0 : 6.0) * uTexel).rg;
				float cost = shapeCost(c, 1.0);
				if(cost < best)
				{
					best = cost;
					found = c;
				}
			}
#ifdef STILL_TIE
	// Standing still wins whenever it fits well in itself and about as well as the best found: on
	// something smooth whose light changed between the pictures every motion fits alike, and the
	// search had left it the scenery's.
	float still = shapeCost(vec2(0.0), 1.0);
	if(still < 0.1 && still <= best + STILL_TIE)
		found = vec2(0.0);
#endif
	color = vec4(found, own.b, own.a);
}
)";

// Blue: the motion found the other way, at the spot this one came from, leads back here. Alpha:
// that, or the motion fits the pictures well enough anyway; such a spot keeps what it has.
const char *const AGREE_BODY = R"(
uniform sampler2D uOther;
uniform sampler2D uCamera;
uniform float uCameraSign;
void main()
{
	vec2 f = texture(uFlow, vUv).rg;
	vec2 o = texture(uOther, vUv - f).rg;
	float agree = px(f + o) < 12.0 ? 1.0 : 0.0;
	float keep = (agree > 0.5 || shapeCost(f, 1.0) < 0.1) ? 1.0 : 0.0;
#ifdef GEOM
	// Scenery has come out from behind something here only if, in the other picture, the place the
	// camera's motion says it came from was taken by something moving otherwise. A spot that fails
	// the first test without that (the middle of a face whose light changed) is not such scenery,
	// and keeps its own motion. (The covering and uncovering test of the frame-rate converters.)
	vec2 camera = texelFetch(uCamera, ivec2(0), 0).rg * uCameraSign;
	vec2 there = -texture(uOther, vUv - camera).rg;
	if(px(there - camera) < GEOM)
		keep = 1.0;
#ifdef OCCLUDER
	// And the edge of the thing in front is not scenery behind it: a spot that fits the motion of
	// that thing belongs to it, takes that motion, and is left alone. Without this the fill ate a
	// few spots into every outline: a neck, an arm, the rim of a head drawn as what was behind.
	else if(keep < 0.5 && shapeCost(there, 1.0) < OCCLUDER)
	{
		f = there;
		keep = 1.0;
		agree = 1.0;
	}
#endif
#endif
	color = vec4(f, agree, keep);
}
)";

// The motion of the picture as a whole: the average over the spots where both ways agree, in two
// steps down to a single point. Done twice, the second time leaving out what moves unlike the first
// answer: a character filling a fifth of the screen pulls a plain average a fifth of the way towards
// standing still, and this is meant to be the scenery's motion.
const char *const WHOLE_FIRST = R"(#version 300 es
precision highp float;
uniform sampler2D uFlow;
uniform sampler2D uAround;
uniform float uWithin;
uniform vec2 uSize;
uniform ivec2 uFrom;
in vec2 vUv;
out vec4 color;
void main()
{
	ivec2 start = ivec2(gl_FragCoord.xy) * 16;
	vec2 around = texelFetch(uAround, ivec2(0), 0).rg;
	vec3 sum = vec3(0.0);
	for(int j = 0; j < 16; j++)
		for(int i = 0; i < 16; i++)
		{
			ivec2 p = start + ivec2(i, j);
			if(p.x >= uFrom.x || p.y >= uFrom.y)
				continue;
			vec4 spot = texelFetch(uFlow, p, 0);
			float counted = spot.b * (uWithin > 0.0 && length((spot.rg - around) * uSize) > uWithin ? 0.0 : 1.0);
			sum += vec3(spot.rg * counted, counted);
		}
	color = vec4(sum / 256.0, 1.0);
}
)";

const char *const WHOLE_LAST = R"(#version 300 es
precision highp float;
uniform sampler2D uFlow;
uniform ivec2 uFrom;
in vec2 vUv;
out vec4 color;
void main()
{
	vec3 sum = vec3(0.0);
	for(int j = 0; j < uFrom.y; j++)
		for(int i = 0; i < uFrom.x; i++)
			sum += texelFetch(uFlow, ivec2(i, j), 0).rgb;
	color = vec4(sum.rg / max(sum.b, 0.0001), 0.0, 1.0);
}
)";

// A spot the two ways disagree on takes the motion of a spot they agree on, looked for in eight
// directions out to an eighth of the picture: of those found, the one moving most like the picture
// as a whole. That is the scenery, and scenery is what comes out from behind things. (Which of two
// motions is the one behind cannot be told from two pictures alone; this is a guess, and the right
// one for a camera turning around a character and for something crossing a still view alike.)
const char *const FILL_WIDE = R"(#version 300 es
precision highp float;
uniform sampler2D uFlow;
uniform sampler2D uWhole;
uniform float uWholeSign;
uniform vec2 uSize;
uniform ivec2 uFrom;
in vec2 vUv;
out vec4 color;
void main()
{
	ivec2 here = ivec2(gl_FragCoord.xy);
	vec4 own = texelFetch(uFlow, here, 0);
	vec2 found = own.rg;
	float partner = own.b;
	if(own.a < 0.5)
	{
		partner = 0.0;
		vec2 whole = texelFetch(uWhole, ivec2(0), 0).rg * uWholeSign;
		float best = 1.0e9;
		for(int s = 0; s < 6; s++)
			for(int j = -1; j <= 1; j++)
				for(int i = -1; i <= 1; i++)
				{
					if(i == 0 && j == 0)
						continue;
					ivec2 p = clamp(here + ivec2(i, j) * (32 >> s), ivec2(0), uFrom - 1);
					vec4 c = texelFetch(uFlow, p, 0);
					float d = length((c.rg - whole) * uSize);
					if(c.b > 0.5 && d < best)
					{
						best = d;
						found = c.rg;
					}
				}
	}
	color = vec4(found, partner, 1.0);
}
)";

// The motion at the moment in between, and which of the two pictures may be used there.
//
// What is seen at a spot at that moment is a point of the newer picture on its way back, or a point
// of the older one on its way forward; usually both, the same point. Each is looked for by walking
// along its own field until the walk lands on a point that does arrive at this spot. Scenery about
// to be covered is found only from the older picture, scenery just uncovered only from the newer:
// then only that picture is used, and nothing is mixed in from the thing in front. Where both are
// found and they are two different things (something and the scenery behind it), the one moving
// unlike the picture as a whole is the thing in front. Nothing here is decided by what the pictures
// look like: looks were what let scenery through a face. (The covering and uncovering rule of the
// television frame-rate converters; AMD's interpolation makes the same three-way choice from the
// game's depth.)
//
// Out: the motion in red and green; in blue 0 for the older picture only, 1 for the newer only,
// one half for both.
const char *const SIDES_BODY = R"(
#define uForth uFlow
uniform sampler2D uBack;
uniform sampler2D uWhole;
uniform float uAmount;
void main()
{
	float ahead = 1.0 - uAmount;
	// From the newer picture.
	vec2 n = texture(uForth, vUv).rg;
	for(int i = 0; i < 3; i++)
		n = texture(uForth, vUv + ahead * n).rg;
	vec4 atN = texture(uForth, vUv + ahead * n);
	bool hasN = px(atN.rg - n) < 6.0;
	// From the older one, whose field points backwards.
	vec2 o = -texture(uBack, vUv).rg;
	for(int i = 0; i < 3; i++)
		o = -texture(uBack, vUv - uAmount * o).rg;
	vec4 atO = texture(uBack, vUv - uAmount * o);
	bool hasO = px(-atO.rg - o) < 6.0;
	vec2 whole = texelFetch(uWhole, ivec2(0), 0).rg;
	vec2 motion;
	if(hasN && hasO && px(n - o) < 12.0)
		motion = 0.5 * (n + o);
	else if(hasN && hasO)
		motion = px(n - whole) > px(o - whole) ? n : o;
	else if(hasN)
		motion = n;
	else if(hasO)
		motion = o;
	else
		// Neither walk settles: the camera's motion, which is right for scenery and is what such
		// a spot most often is.
		motion = whole;
	// Each picture is used only if the point at its end of this motion does move this way. Where
	// scenery is about to go behind something, the newer end lands on that something, which moves
	// otherwise: the older picture alone is used. Just uncovered, the other way round.
#ifndef SIDE_EDGES
#define SIDE_EDGES 12.0
#endif
	bool newerEnd = px(texture(uForth, vUv + ahead * motion).rg - motion) < SIDE_EDGES;
	bool olderEnd = px(-texture(uBack, vUv - uAmount * motion).rg - motion) < SIDE_EDGES;
	float side = newerEnd == olderEnd ? 0.5 : newerEnd ? 1.0 : 0.0;
#ifdef STILL_Q
	// What stays put on the screen stays put: where the two pictures show the same shape at this
	// very spot, at least as well as the motion found explains them, nothing moves here. A smooth
	// head whose light changed is given the scenery's motion by the search (every motion fits it
	// alike), and drawn with it the scenery showed through. (AMD's optical flow ends its search on
	// the same test.)
	float moved = shapeCost(motion, uAmount);
	float still = shapeCost(vec2(0.0), uAmount);
#ifdef ALIKE_BOTH
	// One picture alone is for where the two show different things. Where the two ends look alike
	// they are mixed as usual: inside something smooth the fields are unsure of themselves, and a
	// patch of it drawn from one picture only takes that picture's light, a blotch.
	if(moved < ALIKE_BOTH)
		side = 0.5;
#endif
#ifndef STILL_MAX
#define STILL_MAX 0.1
#endif
	if(still < STILL_MAX && still <= moved + STILL_Q)
	{
		motion = vec2(0.0);
		side = 0.5;
	}
#endif
	color = vec4(motion, side, 1.0);
}
)";

// Draws the picture in between from what SIDES found. Between the spots of the motion, the spot
// nearest decides which pictures are used; where that is both, the four spots around are tried and
// the one whose two ends look most alike is kept, so the outline of a character is not drawn with
// a mix of its motion and the scenery's.
const char *const WARP_SIDES = R"(#version 300 es
precision highp float;
uniform sampler2D uOlder;
uniform sampler2D uNewer;
uniform sampler2D uFlow;
uniform float uAmount;
uniform vec2 uSize;
in vec2 vUv;
out vec4 color;
float inside(vec2 p)
{
	return step(0.0, p.x) * step(p.x, 1.0) * step(0.0, p.y) * step(p.y, 1.0);
}
void main()
{
	vec3 stillOlder = texture(uOlder, vUv).rgb;
	vec3 stillNewer = texture(uNewer, vUv).rgb;
	float change = distance(sqrt(stillOlder), sqrt(stillNewer));
	float unchanged = 1.0 - smoothstep(0.01, 0.04, change);
	float agreeing = unchanged;
	for(int i = 0; i < 4; i++)
	{
		vec2 off = (i == 0 ? vec2(2.0, 0.0) : i == 1 ? vec2(-2.0, 0.0) : i == 2 ? vec2(0.0, 2.0) : vec2(0.0, -2.0)) / uSize;
		agreeing += 1.0 - smoothstep(0.01, 0.04, distance(sqrt(texture(uOlder, vUv + off).rgb), sqrt(texture(uNewer, vUv + off).rgb)));
	}
	float settled = smoothstep(2.0, 3.0, agreeing);
	if(change < 0.01 && settled > 0.5)
	{
		color = vec4(stillNewer, 1.0);
		return;
	}
	float ahead = 1.0 - uAmount;
	ivec2 size = textureSize(uFlow, 0);
	vec2 at = vUv * vec2(size) - 0.5;
	ivec2 base = ivec2(floor(at));
	vec4 nearest = texelFetch(uFlow, clamp(ivec2(floor(at + 0.5)), ivec2(0), size - 1), 0);
	vec2 c = nearest.rg;
#ifdef SOFT_SIDES
	// Which pictures are used changes gradually from spot to spot, not in squares.
	float side = texture(uFlow, vUv).b;
#else
	float side = nearest.b;
#endif
	vec3 a = texture(uOlder, vUv - uAmount * c).rgb;
	vec3 b = texture(uNewer, vUv + ahead * c).rgb;
	if(side > 0.25 && side < 0.75)
	{
		float fit = distance(sqrt(a), sqrt(b)) - 0.02;
		for(int j = 0; j < 2; j++)
			for(int i = 0; i < 2; i++)
			{
				vec4 d = texelFetch(uFlow, clamp(base + ivec2(i, j), ivec2(0), size - 1), 0);
				if(d.b < 0.25 || d.b > 0.75)
					continue;
				vec3 ca = texture(uOlder, vUv - uAmount * d.rg).rgb;
				vec3 cb = texture(uNewer, vUv + ahead * d.rg).rgb;
				float cost = distance(sqrt(ca), sqrt(cb));
				if(cost < fit)
				{
					fit = cost;
					c = d.rg;
					a = ca;
					b = cb;
				}
			}
	}
#ifdef SOFT_SIDES
	float weightOlder = (1.0 - uAmount) * clamp(2.0 - 2.0 * side, 0.0, 1.0) * inside(vUv - uAmount * c) + 0.001;
	float weightNewer = uAmount * clamp(2.0 * side, 0.0, 1.0) * inside(vUv + ahead * c) + 0.001;
#else
	float weightOlder = (1.0 - uAmount) * (side < 0.75 ? 1.0 : 0.0) * inside(vUv - uAmount * c) + 0.001;
	float weightNewer = uAmount * (side > 0.25 ? 1.0 : 0.0) * inside(vUv + ahead * c) + 0.001;
#endif
	vec3 result = (weightOlder * a + weightNewer * b) / (weightOlder + weightNewer);
	color = vec4(mix(result, stillNewer, unchanged * settled), 1.0);
}
)";

GLuint compile(GLenum type, const char *source)
{
	GLuint shader = glCreateShader(type);
	glShaderSource(shader, 1, &source, nullptr);
	glCompileShader(shader);
	GLint ok = GL_FALSE;
	glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
	if(!ok)
	{
		char log[512] = {0};
		glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
		LOGE("Motion shader does not compile: %s", log);
		glDeleteShader(shader);
		return 0;
	}
	return shader;
}

GLuint link(const char *fragment_source, const char *second_part = nullptr)
{
	std::string whole = fragment_source;
	if(second_part)
		whole += second_part;
	size_t first_line = whole.find('\n');
	if(first_line != std::string::npos)
		whole.insert(first_line, SETTINGS);
	GLuint vertex = compile(GL_VERTEX_SHADER, VERTEX);
	GLuint fragment = compile(GL_FRAGMENT_SHADER, whole.c_str());
	GLuint program = 0;
	if(vertex && fragment)
	{
		program = glCreateProgram();
		glAttachShader(program, vertex);
		glAttachShader(program, fragment);
		glLinkProgram(program);
		GLint ok = GL_FALSE;
		glGetProgramiv(program, GL_LINK_STATUS, &ok);
		if(!ok)
		{
			LOGE("Motion shader does not link");
			glDeleteProgram(program);
			program = 0;
		}
	}
	if(vertex)
		glDeleteShader(vertex);
	if(fragment)
		glDeleteShader(fragment);
	return program;
}

GLuint make_texture(GLenum format, int width, int height)
{
	GLuint texture = 0;
	glGenTextures(1, &texture);
	glBindTexture(GL_TEXTURE_2D, texture);
	glTexStorage2D(GL_TEXTURE_2D, 1, format, width, height);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
	glBindTexture(GL_TEXTURE_2D, 0);
	return texture;
}

void bind(int unit, GLuint texture)
{
	glActiveTexture(GL_TEXTURE0 + unit);
	glBindTexture(GL_TEXTURE_2D, texture);
}

} // namespace

bool MotionFlow::Create(int width, int height)
{
	width_ = width;
	height_ = height;
	shrink_first_ = link(SHRINK_FIRST);
	shrink_ = link(SHRINK);
	match_ = link(MATCH_COMMON, MATCH_BODY);
	spread_ = link(MATCH_COMMON, SPREAD_BODY);
	fill_ = link(FILL);
	median_ = link(MEDIAN);
	cost_ = link(MATCH_COMMON, COST_BODY);
	warp_ = link(WARP);
	sharpen_ = link(SHAPE_COMMON, SHARPEN_BODY);
	agree_ = link(SHAPE_COMMON, AGREE_BODY);
	whole_first_ = link(WHOLE_FIRST);
	whole_last_ = link(WHOLE_LAST);
	fill_wide_ = link(FILL_WIDE);
	whole_search_ = link(WHOLE_SEARCH);
	sides_ = link(SHAPE_COMMON, SIDES_BODY);
	warp_sides_ = link(WARP_SIDES);
	careful_ = sharpen_ && agree_ && whole_first_ && whole_last_ && fill_wide_ && whole_search_ && sides_ && warp_sides_;
	if(!careful_)
		LOGE("The careful motion shaders are missing; drawing in between the plain way");
	// The plain way unless asked otherwise. Measured with the camera turning, the careful way left
	// grey patches on both sides of the character in every picture
	// and took 14 to 17 ms a pair against 5 to 8. "1" brings it back, to work on it.
	char asked[PROP_VALUE_MAX] = {0};
	if(!(__system_property_get("debug.farsofa.carefulflow", asked) > 0 && asked[0] == '1'))
		careful_ = false;
	LOGI("Motion the %s way", careful_ ? "careful" : "plain");
	if(!shrink_first_ || !shrink_ || !match_ || !spread_ || !fill_ || !median_ || !cost_ || !warp_)
	{
		Destroy();
		return false;
	}
	glGenFramebuffers(1, &framebuffer_);
	glGenVertexArrays(1, &vertex_array_);
	for(int level = 0; level < LEVELS; level++)
	{
		int divisor = 4 << level;
		level_width_[level] = (width + divisor - 1) / divisor;
		level_height_[level] = (height + divisor - 1) / divisor;
		for(int i = 0; i < 2; i++)
		{
			luma_[i][level] = make_texture(GL_RGBA8, level_width_[level], level_height_[level]);
			flow_[i][level] = make_texture(GL_RGBA16F, level_width_[level], level_height_[level]);
		}
	}
	trouble_texture_ = make_texture(GL_RGBA8, level_width_[LEVELS - 1], level_height_[LEVELS - 1]);
	for(GLuint &texture : work_)
		texture = make_texture(GL_RGBA16F, level_width_[0], level_height_[0]);
	whole_width_ = (level_width_[0] + 15) / 16;
	whole_height_ = (level_height_[0] + 15) / 16;
	whole_small_ = make_texture(GL_RGBA16F, whole_width_, whole_height_);
	whole_ = make_texture(GL_RGBA16F, 1, 1);
	whole_rough_ = make_texture(GL_RGBA16F, 1, 1);
	camera_ = make_texture(GL_RGBA16F, 1, 1);

	// Motion is kept in half floats; drawing into those is not promised everywhere.
	glBindFramebuffer(GL_FRAMEBUFFER, framebuffer_);
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, flow_[0][0], 0);
	bool complete = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
	if(!complete)
	{
		LOGE("Motion cannot be kept on this device (no drawing into half floats)");
		Destroy();
		return false;
	}
	LOGI("Motion flow ready: %dx%d down to %dx%d", level_width_[0], level_height_[0], level_width_[LEVELS - 1], level_height_[LEVELS - 1]);
	return true;
}

void MotionFlow::Destroy()
{
	for(int level = 0; level < LEVELS; level++)
		for(int i = 0; i < 2; i++)
		{
			glDeleteTextures(1, &luma_[i][level]);
			glDeleteTextures(1, &flow_[i][level]);
			luma_[i][level] = flow_[i][level] = 0;
		}
	glDeleteTextures(1, &trouble_texture_);
	glDeleteTextures(WORK, work_);
	glDeleteTextures(1, &whole_small_);
	glDeleteTextures(1, &whole_);
	glDeleteTextures(1, &whole_rough_);
	for(GLuint &texture : work_)
		texture = 0;
	whole_small_ = whole_ = whole_rough_ = 0;
	for(GLuint program : {sharpen_, agree_, whole_first_, whole_last_, fill_wide_, whole_search_, sides_, warp_sides_})
		if(program)
			glDeleteProgram(program);
	sharpen_ = agree_ = whole_first_ = whole_last_ = fill_wide_ = whole_search_ = sides_ = warp_sides_ = 0;
	glDeleteTextures(1, &camera_);
	camera_ = 0;
	glDeleteFramebuffers(1, &framebuffer_);
	glDeleteVertexArrays(1, &vertex_array_);
	for(GLuint program : {shrink_first_, shrink_, match_, spread_, fill_, median_, cost_, warp_})
		if(program)
			glDeleteProgram(program);
	trouble_texture_ = final_ = framebuffer_ = vertex_array_ = 0;
	shrink_first_ = shrink_ = match_ = spread_ = fill_ = median_ = cost_ = warp_ = 0;
}

// Draws one full-screen pass of [program], already in use with its inputs bound, into [target].
void MotionFlow::Pass(GLuint program, GLuint target, int width, int height)
{
	(void) program;
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target, 0);
	glViewport(0, 0, width, height);
	glDrawArrays(GL_TRIANGLES, 0, 3);
}

// One pass of [program] over the motion at [level]: reads [source], draws into the other texture of
// that size and returns it.
GLuint MotionFlow::Run(GLuint program, int level, GLuint source)
{
	GLuint target = source == flow_[0][level] ? flow_[1][level] : flow_[0][level];
	glUseProgram(program);
	glUniform1i(glGetUniformLocation(program, "uFlow"), 2);
	glUniform2f(glGetUniformLocation(program, "uTexel"), 1.0f / static_cast<float>(level_width_[level]), 1.0f / static_cast<float>(level_height_[level]));
	bind(2, source);
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target, 0);
	glViewport(0, 0, level_width_[level], level_height_[level]);
	glDrawArrays(GL_TRIANGLES, 0, 3);
	return target;
}

// Puts the two brightness pictures of [level] where the matching shaders look for them.
void MotionFlow::UseMatch(int level, float taps, int older, int newer)
{
	for(GLuint program : {match_, spread_})
	{
		glUseProgram(program);
		glUniform1i(glGetUniformLocation(program, "uOlder"), 0);
		glUniform1i(glGetUniformLocation(program, "uNewer"), 1);
		glUniform1f(glGetUniformLocation(program, "uTaps"), taps);
		glUniform1f(glGetUniformLocation(program, "uBias"), 0.05f);
	}
	bind(0, luma_[older][level]);
	bind(1, luma_[newer][level]);
}

GLuint MotionFlow::Match(int level, GLuint previous, GLuint target, int radius, float step, bool finest)
{
	glUseProgram(match_);
	glUniform1i(glGetUniformLocation(match_, "uPrevious"), 2);
	glUniform2f(glGetUniformLocation(match_, "uTexel"), 1.0f / static_cast<float>(level_width_[level]), 1.0f / static_cast<float>(level_height_[level]));
	glUniform1f(glGetUniformLocation(match_, "uStep"), step);
	glUniform1i(glGetUniformLocation(match_, "uRadius"), radius);
	glUniform1f(glGetUniformLocation(match_, "uHasPrevious"), previous ? 1.0f : 0.0f);
	glUniform1f(glGetUniformLocation(match_, "uFinest"), finest ? 1.0f : 0.0f);
	bind(2, previous ? previous : flow_[1][level]);
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target, 0);
	glViewport(0, 0, level_width_[level], level_height_[level]);
	glDrawArrays(GL_TRIANGLES, 0, 3);
	return target;
}

// The motion from the brightness pictures of [older] to those of [newer] (0 or 1: which of the two
// frames given to Estimate), on the grid of the newer. Left in one of the two largest motion textures.
GLuint MotionFlow::Search(int older, int newer)
{
	// The smallest picture: four steps either way cover an eighth of the screen.
	int top = LEVELS - 1;
	UseMatch(top, 1.0f, older, newer);
	GLuint flow = Match(top, 0, flow_[0][top], 4, 1.0f);
	for(int i = 0; i < 4; i++)
		flow = Run(fill_, top, flow);
	flow = Run(median_, top, flow);
	flow = Run(median_, top, flow);
	if(older == 0)
	{
		// The camera's motion, for the careful way: see WHOLE_SEARCH.
		glUseProgram(whole_search_);
		glUniform1i(glGetUniformLocation(whole_search_, "uFlow"), 2);
		glUniform2i(glGetUniformLocation(whole_search_, "uFrom"), level_width_[top], level_height_[top]);
		bind(2, flow);
		Pass(whole_search_, camera_, 1, 1);
	}

	// Each larger one starts from the answer of the one before.
	for(int level = top - 1; level >= 1; level--)
	{
		UseMatch(level, 2.5f, older, newer);
		flow = Match(level, flow, flow_[0][level], 2, 1.0f);
		flow = Run(spread_, level, flow);
		flow = Run(fill_, level, flow);
		flow = Run(fill_, level, flow);
		flow = Run(median_, level, flow);
		flow = Run(median_, level, flow);
	}

	// The largest has four times the spots of the one before, so only the nearest places are tried
	// there, and then half a step: two pixels of the full picture.
	UseMatch(0, 2.5f, older, newer);
	flow = Match(0, flow, flow_[0][0], 1, 1.0f);
	flow = Run(median_, 0, flow);
	flow = Match(0, flow, flow == flow_[0][0] ? flow_[1][0] : flow_[0][0], 1, 0.5f, true);
	flow = Run(median_, 0, flow);
	return flow;
}

// One pass at the largest size of one of the careful shaders, [from] and [to] being 0 or 1 as in Search.
void MotionFlow::Careful(GLuint program, GLuint source, GLuint target, int from, int to)
{
	glUseProgram(program);
	glUniform1i(glGetUniformLocation(program, "uA"), 0);
	glUniform1i(glGetUniformLocation(program, "uB"), 1);
	glUniform1i(glGetUniformLocation(program, "uFlow"), 2);
	glUniform2f(glGetUniformLocation(program, "uTexel"), 1.0f / static_cast<float>(level_width_[0]), 1.0f / static_cast<float>(level_height_[0]));
	glUniform2f(glGetUniformLocation(program, "uSize"), static_cast<float>(width_), static_cast<float>(height_));
	glUniform2i(glGetUniformLocation(program, "uFrom"), level_width_[0], level_height_[0]);
	bind(0, luma_[from][0]);
	bind(1, luma_[to][0]);
	bind(2, source);
	Pass(program, target, level_width_[0], level_height_[0]);
}

// [source] with lone spots that chose differently from all around them put back in line, twice;
// ends in [source] again, using [spare].
void MotionFlow::Calm(GLuint source, GLuint spare)
{
	for(int i = 0; i < 2; i++)
	{
		glUseProgram(median_);
		glUniform1i(glGetUniformLocation(median_, "uFlow"), 2);
		glUniform2f(glGetUniformLocation(median_, "uTexel"), 1.0f / static_cast<float>(level_width_[0]), 1.0f / static_cast<float>(level_height_[0]));
		bind(2, i == 0 ? source : spare);
		Pass(median_, i == 0 ? spare : source, level_width_[0], level_height_[0]);
	}
}

// Fills, in [target], the spots of [field] that [other] (the motion found the other way) disagrees
// with. [from] and [to] as in Search; [sign] is -1 for the field that points backwards.
void MotionFlow::FillWide(GLuint field, GLuint other, GLuint target, int from, int to, float sign)
{
	GLuint marked = work_[4];
	glUseProgram(agree_);
	glUniform1i(glGetUniformLocation(agree_, "uOther"), 3);
	glUniform1i(glGetUniformLocation(agree_, "uCamera"), 4);
	glUniform1f(glGetUniformLocation(agree_, "uCameraSign"), sign);
	bind(3, other);
	bind(4, camera_);
	Careful(agree_, field, marked, from, to);
	if(sign > 0.0f)
	{
		for(int round = 0; round < 2; round++)
		{
			glUseProgram(whole_first_);
			glUniform1i(glGetUniformLocation(whole_first_, "uFlow"), 2);
			glUniform1i(glGetUniformLocation(whole_first_, "uAround"), 3);
			glUniform1f(glGetUniformLocation(whole_first_, "uWithin"), round == 0 ? 0.0f : 48.0f);
			glUniform2f(glGetUniformLocation(whole_first_, "uSize"), static_cast<float>(width_), static_cast<float>(height_));
			glUniform2i(glGetUniformLocation(whole_first_, "uFrom"), level_width_[0], level_height_[0]);
			bind(2, marked);
			bind(3, whole_rough_);
			Pass(whole_first_, whole_small_, whole_width_, whole_height_);
			glUseProgram(whole_last_);
			glUniform1i(glGetUniformLocation(whole_last_, "uFlow"), 2);
			glUniform2i(glGetUniformLocation(whole_last_, "uFrom"), whole_width_, whole_height_);
			bind(2, whole_small_);
			Pass(whole_last_, round == 0 ? whole_rough_ : whole_, 1, 1);
		}
	}
	glUseProgram(fill_wide_);
	glUniform1i(glGetUniformLocation(fill_wide_, "uFlow"), 2);
	glUniform1i(glGetUniformLocation(fill_wide_, "uWhole"), 3);
	glUniform1f(glGetUniformLocation(fill_wide_, "uWholeSign"), sign);
	glUniform2f(glGetUniformLocation(fill_wide_, "uSize"), static_cast<float>(width_), static_cast<float>(height_));
	glUniform2i(glGetUniformLocation(fill_wide_, "uFrom"), level_width_[0], level_height_[0]);
	bind(2, marked);
	bind(3, whole_);
	Pass(fill_wide_, target, level_width_[0], level_height_[0]);
	bind(4, 0);
	bind(3, 0);
}

void MotionFlow::Estimate(GLuint older, GLuint newer)
{
	glBindFramebuffer(GL_FRAMEBUFFER, framebuffer_);
	const GLenum one = GL_COLOR_ATTACHMENT0;
	glDrawBuffers(1, &one);
	glDisable(GL_BLEND);
	glDisable(GL_DEPTH_TEST);
	glBindVertexArray(vertex_array_);

	const GLuint frames[2] = {older, newer};
	for(int frame = 0; frame < 2; frame++)
	{
		glUseProgram(shrink_first_);
		glUniform1i(glGetUniformLocation(shrink_first_, "uSource"), 0);
		glUniform2f(glGetUniformLocation(shrink_first_, "uPixel"), 1.0f / static_cast<float>(width_), 1.0f / static_cast<float>(height_));
		bind(0, frames[frame]);
		Pass(shrink_first_, luma_[frame][0], level_width_[0], level_height_[0]);
		glUseProgram(shrink_);
		glUniform1i(glGetUniformLocation(shrink_, "uSource"), 0);
		for(int level = 1; level < LEVELS; level++)
		{
			bind(0, luma_[frame][level - 1]);
			Pass(shrink_, luma_[frame][level], level_width_[level], level_height_[level]);
		}
	}

	GLuint flow = Search(0, 1);
	final_ = flow;

	glUseProgram(cost_);
	glUniform1i(glGetUniformLocation(cost_, "uOlder"), 0);
	glUniform1i(glGetUniformLocation(cost_, "uNewer"), 1);
	glUniform1f(glGetUniformLocation(cost_, "uTaps"), 2.5f);
	glUniform2f(glGetUniformLocation(cost_, "uTexel"), 1.0f / static_cast<float>(level_width_[0]), 1.0f / static_cast<float>(level_height_[0]));
	glUniform1i(glGetUniformLocation(cost_, "uFlow"), 2);
	bind(2, final_);
	Pass(cost_, trouble_texture_, level_width_[LEVELS - 1], level_height_[LEVELS - 1]);
	trouble_read_ = false;

	projected_for_ = -1.0f;
	if(careful_)
	{
		// The search works in two textures and leaves its answer in one of them; each answer is
		// tidied into a texture of its own before the next search overwrites it.
		Careful(sharpen_, flow, work_[2], 0, 1);
		Calm(work_[2], work_[5]);
		GLuint back = Search(1, 0);
		Careful(sharpen_, back, work_[3], 1, 0);
		Calm(work_[3], work_[5]);
		FillWide(work_[2], work_[3], work_[0], 0, 1, 1.0f);
		Calm(work_[0], work_[5]);
		FillWide(work_[3], work_[2], work_[1], 1, 0, -1.0f);
		Calm(work_[1], work_[5]);
		// What Draw carries a picture on with, past the newer frame: the search's own answer, which
		// the second search has just drawn over.
		glUseProgram(median_);
		glUniform1i(glGetUniformLocation(median_, "uFlow"), 2);
		glUniform2f(glGetUniformLocation(median_, "uTexel"), 1.0f / static_cast<float>(level_width_[0]), 1.0f / static_cast<float>(level_height_[0]));
		bind(2, work_[2]);
		Pass(median_, work_[6], level_width_[0], level_height_[0]);
		final_ = work_[6];
	}

	bind(2, 0);
	bind(1, 0);
	bind(0, 0);
	glUseProgram(0);
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
}

float MotionFlow::Trouble()
{
	if(trouble_read_)
		return trouble_;
	int top = LEVELS - 1;
	std::vector<uint8_t> pixels(static_cast<size_t>(level_width_[top]) * level_height_[top] * 4);
	glBindFramebuffer(GL_FRAMEBUFFER, framebuffer_);
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, trouble_texture_, 0);
	glReadPixels(0, 0, level_width_[top], level_height_[top], GL_RGBA, GL_UNSIGNED_BYTE, pixels.data());
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
	long sum = 0;
	long sum_unmoved = 0;
	long sum_brighter = 0;
	for(size_t i = 0; i < pixels.size(); i += 4)
	{
		sum += pixels[i];
		sum_unmoved += pixels[i + 1];
		sum_brighter += static_cast<long>(pixels[i + 2]) - 128;
	}
	brighter_ = static_cast<float>(sum_brighter) / static_cast<float>(pixels.size() / 4) / 255.0f;
	trouble_ = static_cast<float>(sum) / static_cast<float>(pixels.size() / 4) / 255.0f * 2.0f;
	unmoved_ = static_cast<float>(sum_unmoved) / static_cast<float>(pixels.size() / 4) / 255.0f * 2.0f;
	trouble_read_ = true;
	return trouble_;
}

void MotionFlow::Draw(GLuint target, GLuint older, GLuint newer, float amount, bool between)
{
	glBindFramebuffer(GL_FRAMEBUFFER, framebuffer_);
	const GLenum one = GL_COLOR_ATTACHMENT0;
	glDrawBuffers(1, &one);
	glDisable(GL_BLEND);
	glDisable(GL_DEPTH_TEST);
	glBindVertexArray(vertex_array_);
	if(careful_ && between)
	{
		if(projected_for_ != amount)
		{
			glUseProgram(sides_);
			glUniform1i(glGetUniformLocation(sides_, "uBack"), 3);
			glUniform1i(glGetUniformLocation(sides_, "uWhole"), 4);
			glUniform1f(glGetUniformLocation(sides_, "uAmount"), amount);
			bind(3, work_[1]);
			bind(4, whole_);
			Careful(sides_, work_[0], work_[7], 0, 1);
			bind(4, 0);
			bind(3, 0);
			projected_for_ = amount;
		}
		glUseProgram(warp_sides_);
		glUniform1i(glGetUniformLocation(warp_sides_, "uOlder"), 0);
		glUniform1i(glGetUniformLocation(warp_sides_, "uNewer"), 1);
		glUniform1i(glGetUniformLocation(warp_sides_, "uFlow"), 2);
		glUniform1f(glGetUniformLocation(warp_sides_, "uAmount"), amount);
		glUniform2f(glGetUniformLocation(warp_sides_, "uSize"), static_cast<float>(width_), static_cast<float>(height_));
		bind(0, older);
		bind(1, newer);
		bind(2, work_[7]);
		Pass(warp_sides_, target, width_, height_);
		bind(2, 0);
		bind(1, 0);
		bind(0, 0);
		glUseProgram(0);
		glBindFramebuffer(GL_FRAMEBUFFER, 0);
		return;
	}
	glUseProgram(warp_);
	glUniform1i(glGetUniformLocation(warp_, "uOlder"), 0);
	glUniform1i(glGetUniformLocation(warp_, "uNewer"), 1);
	glUniform1i(glGetUniformLocation(warp_, "uFlow"), 2);
	glUniform1f(glGetUniformLocation(warp_, "uAmount"), amount);
	glUniform1f(glGetUniformLocation(warp_, "uBetween"), between ? 1.0f : 0.0f);
	glUniform2f(glGetUniformLocation(warp_, "uSize"), static_cast<float>(width_), static_cast<float>(height_));
	bind(0, older);
	bind(1, newer);
	bind(2, final_);
	Pass(warp_, target, width_, height_);
	bind(2, 0);
	bind(1, 0);
	bind(0, 0);
	glUseProgram(0);
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
}
