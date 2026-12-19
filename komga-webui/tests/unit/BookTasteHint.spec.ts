import Vue from 'vue'
import {shallowMount} from '@vue/test-utils'
import BookTasteHint from '@/components/BookTasteHint.vue'

const flush = async () => {
  await Promise.resolve()
  await Vue.nextTick()
}

const result = {
  decision: 'GOOD',
  matchPercent: 85,
  preferredTags: ['Adventure'],
  dislikedTags: ['Cliffhanger'],
}

function render(get: jest.Mock) {
  const state = Vue.observable({komgaUsers: {me: {id: 'owner'}}})
  const wrapper = shallowMount(BookTasteHint, {
    propsData: {bookId: 'book/one'},
    mocks: {$store: {state}, $http: {get}},
    stubs: ['v-row', 'v-col', 'v-card', 'v-chip'],
  })
  return {wrapper, state}
}

test('renders only the private hint and its returned preference tags', async () => {
  const get = jest.fn().mockResolvedValue({data: result})
  const {wrapper} = render(get)
  await flush()
  expect(get).toHaveBeenCalledWith('/api/v1/taste/books/book%2Fone')
  expect(wrapper.text()).toContain('Good · 85% match')
  expect(wrapper.text()).toContain('Adventure')
  expect(wrapper.text()).toContain('Cliffhanger')
  wrapper.destroy()
})

test('drops the prior response after switching accounts', async () => {
  let finish!: (value: {data: typeof result}) => void
  const get = jest.fn()
    .mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    .mockRejectedValueOnce({response: {status: 404}})
  const {wrapper, state} = render(get)
  state.komgaUsers.me.id = 'other'
  await flush()
  finish({data: result})
  await flush()
  expect(wrapper.text()).toBe('')
  wrapper.destroy()
})

test('does not present a missing score as a percentage', async () => {
  const {wrapper} = render(jest.fn().mockResolvedValue({data: {
    decision: 'UNSURE', matchPercent: null, preferredTags: [], dislikedTags: [],
  }}))
  await flush()
  expect(wrapper.text()).toContain('Unsure')
  expect(wrapper.text()).not.toContain('%')
  wrapper.destroy()
})
