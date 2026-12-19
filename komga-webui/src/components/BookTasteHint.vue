<template>
  <v-row v-if="visibleHint" class="my-1">
    <v-col class="py-1">
      <v-card outlined class="pa-3">
        <div class="text-overline">Model hint</div>
        <div class="text-subtitle-1 font-weight-medium">
          {{ decisionLabel }}<template v-if="visibleHint.matchPercent != null"> · {{ visibleHint.matchPercent }}% match</template>
        </div>
        <div class="text-caption">An estimate based on your ratings, not a verdict.</div>
        <v-row v-if="visibleHint.preferredTags.length || visibleHint.dislikedTags.length" class="mt-1">
          <v-col cols="12" sm="6" class="py-1">
            <div class="text-caption font-weight-medium">Preferred tags</div>
            <span v-if="!visibleHint.preferredTags.length" class="text-caption">None</span>
            <v-chip v-for="tag in visibleHint.preferredTags" :key="tag" small outlined class="me-1 mb-1">{{ tag }}</v-chip>
          </v-col>
          <v-col cols="12" sm="6" class="py-1">
            <div class="text-caption font-weight-medium">Disliked tags</div>
            <span v-if="!visibleHint.dislikedTags.length" class="text-caption">None</span>
            <v-chip v-for="tag in visibleHint.dislikedTags" :key="tag" small outlined class="me-1 mb-1">{{ tag }}</v-chip>
          </v-col>
        </v-row>
      </v-card>
    </v-col>
  </v-row>
</template>

<script lang="ts">
import Vue from 'vue'

interface TasteHint {
  decision: 'GOOD' | 'BAD' | 'UNSURE'
  matchPercent: number | null
  preferredTags: string[]
  dislikedTags: string[]
}

export default Vue.extend({
  props: {
    bookId: {type: String, required: true},
  },
  data: () => ({
    hint: null as TasteHint | null,
    hintKey: '',
    request: 0,
  }),
  computed: {
    requestKey(): string {
      const id = this.$store.state.komgaUsers.me.id
      return id && this.bookId ? JSON.stringify([id, this.bookId]) : ''
    },
    visibleHint(): TasteHint | null {
      return this.requestKey && this.hintKey === this.requestKey ? this.hint : null
    },
    decisionLabel(): string {
      return this.visibleHint?.decision === 'GOOD' ? 'Good' : this.visibleHint?.decision === 'BAD' ? 'Bad' : 'Unsure'
    },
  },
  watch: {
    requestKey: {
      immediate: true,
      async handler(key: string) {
        const request = ++this.request
        this.hint = null
        this.hintKey = ''
        if (!key) return
        try {
          const {data} = await this.$http.get<TasteHint>('/api/v1/taste/books/' + encodeURIComponent(this.bookId))
          if (request === this.request && key === this.requestKey) {
            this.hint = data
            this.hintKey = key
          }
        } catch (_) {
          // An unavailable or unauthorized model hint does not affect the book page.
        }
      },
    },
  },
  beforeDestroy() {
    this.request++
  },
})
</script>
