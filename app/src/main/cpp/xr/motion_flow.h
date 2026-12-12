// SPDX-License-Identifier: AGPL-3.0-only

#ifndef FARSOFA_MOTION_FLOW_H
#define FARSOFA_MOTION_FLOW_H

#include <GLES3/gl3.h>

/**
 * Finds how the picture moved between two frames and draws frames in between, or ahead of, them.
 *
 * The headset's own frame prediction follows motion of up to a few dozen pixels and gives up beyond
 * that, which is most of what a camera turn in a game at 30 frames a second is. This does the work
 * in shaders: both frames are shrunk to a ladder of small brightness pictures, the motion is found
 * on the smallest one first and refined on each larger one, and the full picture is then moved
 * along the motion found.
 *
 * Everything here belongs to the thread that owns the GL context.
 */
class MotionFlow
{
	public:
		/** Returns false, with nothing left behind, when this device cannot do it. */
		bool Create(int width, int height);
		void Destroy();

		/** Works out the motion from [older] to [newer]. Once per pair. */
		void Estimate(GLuint older, GLuint newer);

		/**
		 * Draws into [target]. With [between], the picture [amount] of the way from the older frame
		 * to the newer (0..1). Without, the newer frame carried [amount] of a step further on.
		 */
		void Draw(GLuint target, GLuint older, GLuint newer, float amount, bool between);

		/**
		 * How badly the two frames still disagree under the motion found, once the graphics chip has
		 * had time to finish Estimate (ask a refresh or more later). Around 0.15 for ordinary play;
		 * well above it when no motion explains the change at all: a fade, a menu sliding over.
		 */
		float Trouble();
		/** The same measure with no motion applied at all: how much the pair differs to begin with. */
		float Unmoved() const { return unmoved_; }
		/**
		 * True when the motion found does not explain how the two frames differ: they fit badly, and
		 * hardly better than if nothing had moved. Fine twigs or grass in motion fit badly too, but
		 * far better than unmoved, and are not this.
		 */
		bool Unexplained()
		{
			float trouble = Trouble();
			// The whole screen growing lighter or darker is a fade or a menu coming up over the game;
			// a camera turning leaves the brightness of the whole about where it was. Not quite, though:
			// turning towards the sky or a wall moves it by this much as well, and one pair in ten was
			// let by for it in play, each a stumble. So brightness counts only where the motion found
			// explains the pair poorly too (in play it leaves about a third of the difference).
			bool lighter = brighter_ > 0.02f || brighter_ < -0.02f;
			return (trouble > 0.26f && trouble > 0.7f * unmoved_) || (lighter && trouble > 0.55f * unmoved_);
		}
		float Brighter() const { return brighter_; }

	private:
		static const int LEVELS = 5; // 1/4, 1/8, 1/16, 1/32 and 1/64 of the picture
		void Pass(GLuint program, GLuint target, int width, int height);
		GLuint Run(GLuint program, int level, GLuint source);
		static const int WORK = 8;
		void UseMatch(int level, float taps, int older, int newer);
		GLuint Search(int older, int newer);
		void Careful(GLuint program, GLuint source, GLuint target, int from, int to);
		void Calm(GLuint source, GLuint spare);
		void FillWide(GLuint field, GLuint other, GLuint target, int from, int to, float sign);
		GLuint Match(int level, GLuint previous, GLuint target, int radius, float step, bool finest = false);

		int width_ = 0;
		int height_ = 0;
		int level_width_[LEVELS] = {0};
		int level_height_[LEVELS] = {0};
		GLuint luma_[2][LEVELS] = {{0}};
		// Motion in red and green (as a fraction of the picture), how well it fits in blue, and in
		// alpha how much there is at that spot to tell motion by. Two per size, drawn into in turn.
		GLuint flow_[2][LEVELS] = {{0}};
		GLuint final_ = 0;
		GLuint trouble_texture_ = 0;
		float trouble_ = 0.0f;
		float unmoved_ = 0.0f;
		float brighter_ = 0.0f;
		bool trouble_read_ = true;
		GLuint framebuffer_ = 0;
		GLuint vertex_array_ = 0;
		GLuint shrink_first_ = 0;
		GLuint shrink_ = 0;
		GLuint match_ = 0;
		GLuint spread_ = 0;
		GLuint fill_ = 0;
		GLuint median_ = 0;
		GLuint cost_ = 0;
		GLuint warp_ = 0;

		// The careful way (see motion_flow.cpp). Motion textures of the largest size: 0 the field on
		// the newer frame's grid, filled; 1 the one on the older's, pointing backwards, filled; 2 and
		// 3 the same two before filling; 4 and 5 scratch; 6 the search's own answer, for carrying a
		// frame on; 7 the motion at the moment in between last asked for, with which pictures to use.
		bool careful_ = false;
		GLuint work_[WORK] = {0};
		GLuint whole_small_ = 0;
		GLuint whole_ = 0; // one point: the motion of the picture as a whole
		GLuint whole_rough_ = 0; // the first, plain average it is refined from
		int whole_width_ = 0;
		int whole_height_ = 0;
		float projected_for_ = -1.0f;
		GLuint sharpen_ = 0;
		GLuint agree_ = 0;
		GLuint whole_first_ = 0;
		GLuint whole_last_ = 0;
		GLuint fill_wide_ = 0;
		GLuint whole_search_ = 0;
		GLuint sides_ = 0;
		GLuint warp_sides_ = 0;
		GLuint camera_ = 0; // one point: the camera's motion as the smallest picture has it
};

#endif
